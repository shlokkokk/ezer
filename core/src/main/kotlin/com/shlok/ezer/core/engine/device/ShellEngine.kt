package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.Backoff
import com.shlok.ezer.core.device.shell.BuiltinShellControl
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellPlatform
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.HelperRestart
import com.shlok.ezer.core.device.shell.PairingDiscovery
import com.shlok.ezer.core.device.shell.RootStart
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps the shell helper alive. Events come from any thread; each one is one step under [lock] that decides what is
 * shown and what is due. At most one start ([running]) and one timer ([due]) exist, and the slow work of a start or a
 * pairing happens outside the lock in [HelperStarter] and [CodeOffer].
 */
class ShellEngine(
    platform: BuiltinShellPlatform,
    private val helper: StateFlow<Any?>,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val backoff: Backoff = Backoff(),
    private val graceMs: Long = 3_000L,
    handoffTimeoutMs: Long = 15_000L,
    discoveryTimeoutMs: Long = 10 * 60_000L,
    pairingPortTimeoutMs: Long = 5_000L,
    private val autoOn: WirelessAutoOn? = null,
) : BuiltinShellControl {
    private val phone = ShellPhone(platform, ::note)
    private val starter = HelperStarter(phone, helper, io, autoOn, handoffTimeoutMs, ::note)
    private val search = PairingWindowSearch(phone, scope, io, discoveryTimeoutMs, pairingPortTimeoutMs, ::note)
    private val offer = CodeOffer(phone, search, io, ::note)

    private val lock = Any()
    private var watching = false
    private var running: Job? = null
    /** The start before, which may still be busy in a blocking call after its cancel. */
    private var last: Job? = null
    private var due: Job? = null
    private var pairing: Pairing? = null
    private var failures = 0
    private var quickDeaths = 0
    private var settling: Job? = null
    private var cooling: Job? = null
    private var question: Job? = null
    /** After "unpair" nothing starts by itself until the user does something. */
    private var forgotten = false
    private var forgetting = false

    private class Pairing(val before: BuiltinShellStatus, val interrupted: Boolean)

    @Volatile var lastError: String? = null
        private set

    private val _status = MutableStateFlow(firstStatus())
    override val status: StateFlow<BuiltinShellStatus> = _status.asStateFlow()
    override val pairingDiscovery: StateFlow<PairingDiscovery> get() = search.shown
    override val paired: Boolean get() = phone.paired
    override val rootStart: Boolean get() = phone.root == RootStart.Ready
    override val shizukuStart: Boolean get() = phone.shizuku.ready

    override val restart: HelperRestart
        get() {
            val shizuku = phone.shizuku
            return when {
                shizuku.ready || shizuku.installed && !phone.paired -> HelperRestart.Shizuku
                phone.paired -> HelperRestart.Wireless
                phone.localPort -> HelperRestart.LocalPort
                phone.usbStarted -> HelperRestart.UsbCommand
                else -> HelperRestart.None
            }
        }

    fun start() {
        synchronized(lock) {
            if (watching) return
            watching = true
        }
        scope.launch {
            var first = true
            helper.collect { now ->
                synchronized(lock) {
                    when {
                        now != null -> arrived()
                        first -> waitForOldHelper()
                        else -> lost()
                    }
                }
                first = false
            }
        }
    }

    /** Somebody wants the helper. */
    fun need() = synchronized(lock) {
        if (helper.value == null && !forgotten && !busy() && due?.isActive != true && cooling?.isActive != true && phone.routes().isNotEmpty()) startNow()
    }

    fun rootChanged() = synchronized(lock) { routeChanged(phone.root == RootStart.Ready) }

    fun shizukuChanged() = synchronized(lock) { routeChanged(phone.shizuku.ready) }

    fun wirelessDebuggingChanged() {
        if (autoOn?.writing == true) return
        if (phone.wirelessDebugging != true) return synchronized(lock) {
            val only = phone.routes().firstOrNull() == HelperRoute.Wireless
            if (only && _status.value in EXPLAINED_BY_SWITCH && !busy() && due?.isActive != true) show(BuiltinShellStatus.WirelessDebuggingOff)
        }
        autoOn?.reset()
        synchronized(lock) { if (phone.paired) routeChanged(open = true) }
    }

    fun wifiAvailable() {
        autoOn?.reset()
        synchronized(lock) { if (_status.value in WAITS_FOR_WIFI) routeChanged(open = true) }
    }

    override suspend fun retry() {
        autoOn?.reset()
        val askRoot = synchronized(lock) {
            forgotten = forgetting
            freshCount()
            helper.value == null && pairing == null && !forgetting && _status.value in ROOT_REFUSED
        }
        if (askRoot && withContext(io) { asksRoot() }) return synchronized(lock) {
            // The answer comes as rootChanged(). The timer only guards against an answer that gets lost.
            if (helper.value == null && pairing == null && !forgetting) {
                stopWork()
                after(ROOT_ANSWER_MS)
            }
        }
        synchronized(lock) { restartNow() }
    }

    override fun startDiscovery() = search.start()

    override fun stopDiscovery() = search.stop()

    override suspend fun startPairing(code: String, port: Int?) {
        val digits = PairingCodeParser.normalize(code)
        val mine = synchronized(lock) {
            if (pairing != null) return
            if (digits == null) return show(BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode))
            Pairing(_status.value, interrupted = running != null || due?.isActive == true).also {
                pairing = it
                stopWork()
                show(BuiltinShellStatus.Connecting)
            }
        }
        var end: PairingEnd? = null
        try {
            search.hold()
            val found = search.shown.value as? PairingDiscovery.Found
            val known = listOfNotNull(port, found?.port) + found?.otherPorts.orEmpty()
            end = offer.run(checkNotNull(digits), known) {
                synchronized(lock) {
                    if (pairing === mine) {
                        phone.tell { setPaired(true) }
                        end = PairingEnd.Paired
                    }
                }
            }
        } finally {
            search.release()
            synchronized(lock) { pairingEnded(mine, end) }
        }
    }

    override suspend fun unpair() = withContext(NonCancellable) {
        val old = synchronized(lock) {
            forgetting = true
            forgotten = true
            pairing = null
            stopWork()
            question?.cancel()
            freshCount()
            last
        }
        try {
            withTimeoutOrNull(STOP_WAIT_MS) { old?.join() }
            withContext(io) {
                phone.tell { setUsbStarted(false) }
                phone.tell { stopHelper() }
                phone.tell { forget() }
                phone.tell { setPaired(false) }
                phone.tell { setLocalPortAuthorized(false) }
            }
        } finally {
            synchronized(lock) {
                forgetting = false
                forgotten = true
                stopWork()
                lastError = null
                _status.value = BuiltinShellStatus.NotPaired
            }
        }
    }

    // Everything below runs under [lock].

    private fun arrived() {
        forgotten = forgetting
        failures = 0
        lastError = null
        due?.cancel()
        settling?.cancel()
        settling = scope.launch {
            delay(SETTLED_MS)
            synchronized(lock) { quickDeaths = 0 }
        }
        autoOn?.reset()
        show(BuiltinShellStatus.Running)
        if (!phone.paired && !phone.shizuku.ready && phone.root == RootStart.Off) startedByUsb()
    }

    private fun startedByUsb() {
        phone.tell { setUsbStarted(true) }
        if (phone.localPort || question?.isActive == true || forgetting) return
        question = scope.launch(io) {
            val yes = try {
                phone.platform.authorizeLocalPort()
            } catch (e: Exception) {
                passOnCancel(e)
                false
            }
            synchronized(lock) { if (yes && !forgotten) phone.tell { setLocalPortAuthorized(true) } }
        }
    }

    private fun lost() {
        if (settling?.isActive == true) quickDeaths++
        settling?.cancel()
        when {
            forgotten -> show(BuiltinShellStatus.NotPaired)
            busy() -> show(BuiltinShellStatus.Connecting)
            phone.routes().isEmpty() -> waitForUsbOrRest()
            quickDeaths >= backoff.maxAttempts -> rest()
            else -> after(LOST_WAIT_MS)
        }
    }

    /** The helper starts and dies at once, over and over. The user can still ask for it, everybody else waits. */
    private fun rest() {
        show(BuiltinShellStatus.Failed(BuiltinShellFailure.HelperStartFailed))
        cooling = scope.launch {
            delay(COOLING_MS)
            synchronized(lock) { quickDeaths = 0 }
        }
    }

    /** At app start a helper from before may still live and report by itself. */
    private fun waitForOldHelper() {
        val routes = phone.routes()
        when {
            busy() || due?.isActive == true -> Unit
            routes.isEmpty() -> waitForUsbOrRest()
            else -> after(if (routes.first() == HelperRoute.Shizuku) 0L else graceMs)
        }
    }

    private fun waitForUsbOrRest() {
        if (phone.usbStarted) after(graceMs) else show(resting())
    }

    private fun routeChanged(open: Boolean) {
        if (open) forgotten = forgetting
        if (forgotten) {
            if (!busy() && helper.value == null && phone.routes().isEmpty()) show(resting())
            return
        }
        freshCount()
        restartNow()
    }

    /** What changed may be just what the running start lacks, so it is not waited for. */
    private fun restartNow() {
        if (pairing != null || forgetting || running != null && helper.value != null) return
        startNow()
    }

    private fun startNow() {
        stopWork()
        if (helper.value != null) return show(BuiltinShellStatus.Running)
        if (phone.routes().isEmpty()) return show(resting())
        show(BuiltinShellStatus.Connecting)
        val before = last
        val job = scope.launch(start = CoroutineStart.LAZY) {
            before?.join()
            val end = starter.run()
            synchronized(lock) { if (running === coroutineContext[Job]) ended(end) }
        }
        running = job
        last = job
        job.start()
    }

    private fun ended(end: StartEnd) {
        running = null
        when {
            helper.value != null -> show(BuiltinShellStatus.Running)
            end == StartEnd.Arrived -> lost()
            end == StartEnd.NoRoute -> show(resting())
            end is StartEnd.Stopped -> stopped(end)
        }
    }

    private fun stopped(end: StartEnd.Stopped) {
        show(end.status)
        val failure = (end.status as? BuiltinShellStatus.Failed)?.reason
        val wait = when {
            end.againInMs != null -> end.againInMs
            failure != null && ShellFailures.retryable(failure) -> BackoffDelay.delayAfter(backoff, ++failures)
            else -> null
        }
        if (wait != null) after(wait, meanwhile = null)
    }

    private fun pairingEnded(mine: Pairing, end: PairingEnd?) {
        if (pairing !== mine) return
        pairing = null
        when (end) {
            PairingEnd.Paired -> {
                search.stop()
                autoOn?.reset()
                forgotten = false
                freshCount()
                startNow()
            }
            is PairingEnd.WrongCode -> {
                search.keep(end.port)
                show(BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode))
            }
            is PairingEnd.Failed -> {
                search.stop()
                show(BuiltinShellStatus.Failed(end.failure))
            }
            null -> {
                search.rest()
                show(mine.before)
                if (mine.interrupted) startNow()
            }
        }
    }

    /** Makes a start due in [ms]. When nothing can be started by then, the resting status is shown. */
    private fun after(ms: Long, meanwhile: BuiltinShellStatus? = BuiltinShellStatus.Connecting) {
        if (meanwhile != null) show(meanwhile)
        if (due?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            delay(ms)
            synchronized(lock) { if (due === coroutineContext[Job]) startNow() }
        }
        due = job
        job.start()
    }

    private fun stopWork() {
        due?.cancel()
        due = null
        running?.cancel()
        running = null
    }

    private fun busy(): Boolean = running != null || pairing != null || forgetting

    private fun freshCount() {
        failures = 0
        quickDeaths = 0
        cooling?.cancel()
    }

    private fun show(status: BuiltinShellStatus) {
        _status.value = if (helper.value != null && !forgotten) BuiltinShellStatus.Running else status
    }

    private fun firstStatus(): BuiltinShellStatus = when {
        helper.value != null -> BuiltinShellStatus.Running
        phone.routes().isNotEmpty() || phone.usbStarted -> BuiltinShellStatus.Connecting
        else -> resting()
    }

    /** What to show when no route is open. */
    private fun resting(): BuiltinShellStatus {
        val shizuku = phone.shizuku
        val root = phone.root
        val rootFailure = SuProbeHelper.failureOf(root)
        return when {
            rootFailure != null -> BuiltinShellStatus.Failed(rootFailure)
            phone.usbStarted -> BuiltinShellStatus.Failed(BuiltinShellFailure.UsbHelperStopped)
            shizuku.installed && !phone.paired -> BuiltinShellStatus.Failed(shizuku.failure())
            else -> BuiltinShellStatus.NotPaired
        }
    }

    private fun asksRoot(): Boolean {
        var asked = false
        phone.tell { asked = requestRootStart() }
        return asked
    }

    private fun note(error: Throwable) {
        lastError = ShellFailures.line(error)
    }

    private companion object {
        const val LOST_WAIT_MS = 2_000L
        const val STOP_WAIT_MS = 5_000L
        const val ROOT_ANSWER_MS = 65_000L
        /** A helper that lives this long counts as healthy. Dying earlier again and again ends the restarts. */
        const val SETTLED_MS = 30_000L
        const val COOLING_MS = 60_000L
        val ROOT_REFUSED = listOf(BuiltinShellFailure.RootDenied, BuiltinShellFailure.RootNoAnswer, BuiltinShellFailure.RootNoShellUid)
            .map { BuiltinShellStatus.Failed(it) }
        /** Failures of a wireless start that a switch turned off explains. */
        val EXPLAINED_BY_SWITCH = setOf(
            BuiltinShellFailure.ConnectFailed, BuiltinShellFailure.HelperStartFailed, BuiltinShellFailure.NoWifi, BuiltinShellFailure.Unknown,
        ).map { BuiltinShellStatus.Failed(it) }
        val WAITS_FOR_WIFI = setOf(
            BuiltinShellStatus.WirelessDebuggingOff,
            BuiltinShellStatus.Failed(BuiltinShellFailure.NoWifi),
            BuiltinShellStatus.Failed(BuiltinShellFailure.WifiNotAllowed),
        )
    }
}
