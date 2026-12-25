package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbConnectionException
import com.shlok.ezer.core.device.adb.AdbKeyUnreadableException
import com.shlok.ezer.core.device.adb.AdbPairingException
import com.shlok.ezer.core.device.shell.Backoff
import com.shlok.ezer.core.device.shell.BuiltinShellControl
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellFix
import com.shlok.ezer.core.device.shell.BuiltinShellPlatform
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.HelperRestart
import com.shlok.ezer.core.device.shell.PairingDiscovery
import com.shlok.ezer.core.device.shell.RootStart
import com.shlok.ezer.core.device.shell.SuAnswer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Manages the shell helper lifecycle: route selection (Shizuku, root, local port, wireless),
 * pairing, discovery, death grace windows, and exponential retry backoff.
 */
class ShellEngine(
    private val platform: BuiltinShellPlatform,
    private val helper: StateFlow<Any?>,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val backoff: Backoff = Backoff(),
    private val graceMs: Long = 3_000L,
    private val handoffTimeoutMs: Long = 15_000L,
    private val discoveryTimeoutMs: Long = 10 * 60_000L,
    private val pairingPortTimeoutMs: Long = 5_000L,
    private val autoOn: WirelessAutoOn? = null,
) : BuiltinShellControl {

    private val opLock = Mutex()
    private val stateLock = Any()

    private val _status = MutableStateFlow(computeIdleStatus())
    override val status: StateFlow<BuiltinShellStatus> = _status.asStateFlow()

    private val _pairingDiscovery = MutableStateFlow<PairingDiscovery>(PairingDiscovery.Idle)
    override val pairingDiscovery: StateFlow<PairingDiscovery> = _pairingDiscovery.asStateFlow()

    override val paired: Boolean get() = platform.paired()
    override val rootStart: Boolean get() = platform.rootStart() != RootStart.Off
    override val shizukuStart: Boolean get() = platform.shizukuState().ready

    override val restart: HelperRestart
        get() = when {
            platform.shizukuState().let { it.ready || (it.installed && !platform.paired()) } -> HelperRestart.Shizuku
            platform.paired() -> HelperRestart.Wireless
            platform.localPortAuthorized() -> HelperRestart.LocalPort
            platform.usbStarted() -> HelperRestart.UsbCommand
            else -> HelperRestart.None
        }

    @Volatile
    var lastError: String? = null
        private set

    private var failures = 0
    private var localPortAsked = false
    private var waitingForWifi = false
    private var waitingForSwitch = false
    private var startedOnce = false
    private var unpairing = false
    private var startJob: Job? = null
    private var retryJob: Job? = null
    private var discoveryJob: Job? = null

    fun start() {
        if (startedOnce) return
        startedOnce = true
        scope.launch {
            var seenBefore = helper.value != null
            helper.collect { current ->
                if (current != null) {
                    seenBefore = true
                    onHelperArrived()
                } else if (seenBefore) {
                    onHelperLost()
                }
            }
        }
        if (helper.value == null && hasAnyRouteOrUsb()) {
            scheduleConnect(initialGraceMs())
        }
    }

    fun need() {
        if (helper.value != null) return
        synchronized(stateLock) {
            if (startJob?.isActive == true || retryJob?.isActive == true) return
        }
        triggerImmediateConnect()
    }

    fun rootChanged() {
        failures = 0
        if (helper.value == null && platform.rootStart() == RootStart.Ready) {
            triggerImmediateConnect()
        }
    }

    fun shizukuChanged() {
        failures = 0
        if (helper.value == null) {
            if (platform.shizukuState().ready) {
                triggerImmediateConnect()
            } else if (!hasAnyRouteOrUsb()) {
                _status.value = computeIdleStatus()
            }
        }
    }

    fun wirelessDebuggingChanged() {
        if (autoOn?.writing == true) return
        if (platform.wirelessDebugging() == true) {
            autoOn?.reset()
            failures = 0
            waitingForSwitch = false
            if (helper.value == null && platform.paired()) {
                triggerImmediateConnect()
            }
        }
    }

    fun wifiAvailable() {
        autoOn?.reset()
        if (helper.value != null) return
        if (waitingForWifi || waitingForSwitch) {
            failures = 0
            waitingForWifi = false
            waitingForSwitch = false
            triggerImmediateConnect()
        }
    }

    override fun startDiscovery() {
        discoveryJob?.cancel()
        val keepFound = (_status.value as? BuiltinShellStatus.Failed)?.reason == BuiltinShellFailure.WrongCode
        val prevFound = _pairingDiscovery.value as? PairingDiscovery.Found
        _pairingDiscovery.value = if (keepFound && prevFound != null) prevFound else PairingDiscovery.Searching

        discoveryJob = scope.launch {
            val found = withTimeoutOrNull(discoveryTimeoutMs) {
                while (true) {
                    val ports = withContext(io) {
                        runCatching { platform.findPairingPorts(3_000L) }.getOrDefault(emptyList())
                    }
                    if (ports.isNotEmpty()) {
                        _pairingDiscovery.value = PairingDiscovery.Found(ports.first(), ports.drop(1))
                        return@withTimeoutOrNull true
                    }
                    delay(1_000L)
                }
            }
            if (found == null && _pairingDiscovery.value is PairingDiscovery.Searching) {
                _pairingDiscovery.value = PairingDiscovery.Idle
            }
        }
    }

    override fun stopDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        if (_pairingDiscovery.value is PairingDiscovery.Searching) {
            _pairingDiscovery.value = PairingDiscovery.Idle
        }
    }

    override suspend fun startPairing(code: String, port: Int?) {
        val normalized = PairingCodeParser.normalize(code)
        if (normalized == null) {
            _status.value = BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode)
            return
        }
        val prevStatus = _status.value
        if (!opLock.tryLock()) return
        try {
            stopDiscovery()
            _status.value = BuiltinShellStatus.Connecting
            val currentFound = _pairingDiscovery.value as? PairingDiscovery.Found
            val candidates = LinkedHashSet<Int>()
            port?.let { candidates += it }
            currentFound?.let {
                candidates += it.port
                candidates += it.otherPorts
            }
            if (candidates.isEmpty()) {
                val fresh = withContext(io) {
                    runCatching { platform.findPairingPorts(pairingPortTimeoutMs) }.getOrDefault(emptyList())
                }
                candidates += fresh
            }
            if (candidates.isEmpty()) {
                _status.value = BuiltinShellStatus.Failed(BuiltinShellFailure.PairingWindowClosed)
                return
            }

            var lastFail: BuiltinShellFailure = BuiltinShellFailure.ConnectFailed
            for (candidate in candidates) {
                try {
                    withContext(io) { platform.pair(candidate, normalized) }
                    platform.setPaired(true)
                    _pairingDiscovery.value = PairingDiscovery.Idle
                    failures = 0
                    lastError = null
                    runConnectAttempt(askRoot = false)
                    return
                } catch (c: CancellationException) {
                    _status.value = prevStatus
                    throw c
                } catch (t: Throwable) {
                    recordError(t)
                    val mapped = mapPairingFailure(t)
                    lastFail = mapped
                    if (mapped == BuiltinShellFailure.WrongCode) {
                        _pairingDiscovery.value = PairingDiscovery.Found(candidate)
                        _status.value = BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode)
                        return
                    }
                    if (mapped == BuiltinShellFailure.NotLocal || t is AdbPairingException && t.reason in STOP_PAIRING_REASONS) {
                        _status.value = BuiltinShellStatus.Failed(mapped)
                        return
                    }
                }
            }
            _status.value = BuiltinShellStatus.Failed(lastFail)
        } finally {
            opLock.unlock()
        }
    }

    override suspend fun retry() {
        failures = 0
        autoOn?.reset()
        waitingForWifi = false
        waitingForSwitch = false
        cancelWaits()
        opLock.withLock {
            runConnectAttempt(askRoot = platform.rootStart() in ROOT_RETRYABLE)
        }
    }

    override suspend fun unpair() {
        unpairing = true
        try {
            cancelWaits()
            platform.setPaired(false)
            platform.setUsbStarted(false)
            platform.setLocalPortAuthorized(false)
            platform.stopHelper()
            platform.forget()
            failures = 0
            localPortAsked = false
            waitingForWifi = false
            waitingForSwitch = false
            lastError = null
            _pairingDiscovery.value = PairingDiscovery.Idle
            _status.value = BuiltinShellStatus.NotPaired
        } finally {
            unpairing = false
        }
    }

    private fun onHelperArrived() {
        failures = 0
        lastError = null
        waitingForWifi = false
        waitingForSwitch = false
        retryJob?.cancel()
        retryJob = null
        _status.value = BuiltinShellStatus.Running

        // If started via USB without pairing/root/Shizuku, remember USB start and ask port 5555 once.
        if (!platform.paired() && !shizukuStart && platform.rootStart() != RootStart.Ready) {
            platform.setUsbStarted(true)
            if (!platform.localPortAuthorized() && !localPortAsked) {
                localPortAsked = true
                scope.launch(io) {
                    val ok = runCatching { platform.authorizeLocalPort() }.getOrDefault(false)
                    if (ok) platform.setLocalPortAuthorized(true)
                }
            }
        }
    }

    private fun onHelperLost() {
        if (unpairing) return
        if (hasAnyRoute()) {
            _status.value = BuiltinShellStatus.Connecting
            scheduleConnect(minOf(graceMs, 2_000L))
        } else if (platform.usbStarted()) {
            _status.value = BuiltinShellStatus.Connecting
            retryJob?.cancel()
            retryJob = scope.launch {
                delay(graceMs)
                if (helper.value == null && !hasAnyRoute()) {
                    _status.value = BuiltinShellStatus.Failed(BuiltinShellFailure.UsbHelperStopped)
                }
            }
        } else {
            _status.value = computeIdleStatus()
        }
    }

    private fun scheduleConnect(waitMs: Long) {
        synchronized(stateLock) {
            if (startJob?.isActive == true) return
            if (retryJob?.isActive == true && waitMs > 0L) return
            retryJob?.cancel()
            retryJob = scope.launch {
                if (waitMs > 0L) delay(waitMs)
                if (helper.value == null) {
                    opLock.withLock { runConnectAttempt(askRoot = false) }
                }
            }
        }
    }

    private fun triggerImmediateConnect() {
        synchronized(stateLock) {
            retryJob?.cancel()
            retryJob = null
            if (startJob?.isActive == true) return
            startJob = scope.launch {
                opLock.withLock { runConnectAttempt(askRoot = false) }
            }
        }
    }

    private suspend fun runConnectAttempt(askRoot: Boolean) {
        if (helper.value != null) {
            _status.value = BuiltinShellStatus.Running
            return
        }
        _status.value = BuiltinShellStatus.Connecting

        val routes = buildRoutes(askRoot)
        if (routes.isEmpty()) {
            _status.value = computeIdleStatus()
            return
        }

        var lastFailure: BuiltinShellFailure? = null
        for (i in routes.indices) {
            val fail = tryRoute(routes[i])
            if (fail == null || helper.value != null) {
                failures = 0
                _status.value = BuiltinShellStatus.Running
                return
            }
            lastFailure = fail
        }

        val finalFail = lastFailure ?: BuiltinShellFailure.Unknown
        _status.value = if (finalFail == BuiltinShellFailure.WifiNotAllowed || finalFail == BuiltinShellFailure.NoWifi) {
            if (finalFail == BuiltinShellFailure.NoWifi) waitingForWifi = true else waitingForSwitch = true
            BuiltinShellStatus.Failed(finalFail)
        } else {
            BuiltinShellStatus.Failed(finalFail)
        }

        if (finalFail in RETRYABLE_FAILURES) {
            failures++
            val waitMs = BackoffDelay.delayAfter(backoff, failures)
            if (waitMs != null) {
                scheduleConnect(waitMs)
            }
        }
    }

    private enum class Route { Shizuku, Root, LocalPort, Wireless }

    private fun buildRoutes(askRoot: Boolean): List<Route> = buildList {
        if (platform.shizukuState().ready) add(Route.Shizuku)
        val rs = platform.rootStart()
        if (rs == RootStart.Ready || (askRoot && rs in ROOT_RETRYABLE)) add(Route.Root)
        if (platform.localPortAuthorized()) add(Route.LocalPort)
        if (platform.paired()) add(Route.Wireless)
    }

    private suspend fun tryRoute(route: Route): BuiltinShellFailure? = when (route) {
        Route.Shizuku -> {
            val err = withContext(io) { platform.launchHelperViaShizuku() }
            if (err != null) return err
            val arrived = awaitHelper()
            if (arrived) null else {
                withContext(io) { runCatching { platform.stopHelper() } }
                BuiltinShellFailure.ShizukuBindFailed
            }
        }
        Route.Root -> {
            if (platform.rootStart() in ROOT_RETRYABLE) {
                withContext(io) { platform.requestRootStart() }
            }
            val ans = withContext(io) { platform.launchHelperAsRoot() }
            platform.setRootAnswer(ans)
            when (ans) {
                SuAnswer.Granted -> if (awaitHelper()) null else BuiltinShellFailure.HelperStartFailed
                SuAnswer.Denied -> BuiltinShellFailure.RootDenied
                SuAnswer.NoAnswer -> BuiltinShellFailure.RootNoAnswer
                SuAnswer.WrongUid -> BuiltinShellFailure.RootNoShellUid
                null -> BuiltinShellFailure.RootUnavailable
            }
        }
        Route.LocalPort -> {
            try {
                withContext(io) { platform.launchHelperViaLocalPort() }
                if (awaitHelper()) null else BuiltinShellFailure.UsbHelperStopped
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                recordError(t)
                if (t is AdbConnectionException && t.reason == AdbConnectionException.Reason.UNAUTHORIZED) {
                    platform.setLocalPortAuthorized(false)
                    localPortAsked = false
                }
                BuiltinShellFailure.UsbHelperStopped
            }
        }
        Route.Wireless -> {
            if (platform.wirelessDebugging() == false) {
                val switched = autoOn?.let {
                    if (it.gate(platform.wifiConnected()) == com.shlok.ezer.core.device.shell.AutoOnGate.Act) {
                        withContext(io) { it.turnOn() }
                    } else {
                        false
                    }
                } ?: false
                if (!switched && platform.wirelessDebugging() == false) {
                    val blk = autoOn?.blocked?.value
                    return if (blk == com.shlok.ezer.core.device.shell.AutoOnBlock.NotAllowedHere) {
                        BuiltinShellFailure.WifiNotAllowed
                    } else if (!platform.wifiConnected()) {
                        BuiltinShellFailure.NoWifi
                    } else {
                        BuiltinShellFailure.Unknown
                    }
                }
            }
            try {
                withContext(io) { platform.launchHelper() }
                if (awaitHelper()) null else BuiltinShellFailure.HelperStartFailed
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                recordError(t)
                mapConnectFailure(t)
            }
        }
    }

    private suspend fun awaitHelper(): Boolean =
        withTimeoutOrNull(handoffTimeoutMs) { helper.first { it != null } } != null

    private fun hasAnyRoute(): Boolean =
        platform.shizukuState().ready ||
            platform.rootStart() == RootStart.Ready ||
            platform.localPortAuthorized() ||
            platform.paired()

    private fun hasAnyRouteOrUsb(): Boolean = hasAnyRoute() || platform.usbStarted()

    private fun initialGraceMs(): Long =
        if (platform.shizukuState().ready && !platform.paired() && platform.rootStart() != RootStart.Ready) 0L else graceMs

    private fun computeIdleStatus(): BuiltinShellStatus {
        if (helper.value != null) return BuiltinShellStatus.Running
        if (hasAnyRouteOrUsb()) return BuiltinShellStatus.Connecting
        val shizuku = platform.shizukuState()
        if (shizuku.installed && !shizuku.ready && platform.rootStart() == RootStart.Off) {
            return BuiltinShellStatus.Failed(shizuku.failure())
        }
        val rootFail = SuProbeHelper.failureOf(platform.rootStart())
        if (rootFail != null) {
            return BuiltinShellStatus.Failed(rootFail)
        }
        return BuiltinShellStatus.NotPaired
    }

    private fun cancelWaits() {
        startJob?.cancel()
        startJob = null
        retryJob?.cancel()
        retryJob = null
    }

    private fun recordError(t: Throwable) {
        val reason = when (t) {
            is AdbConnectionException -> " [${t.reason.name}]"
            is AdbPairingException -> " [${t.reason.name}]"
            else -> ""
        }
        val msg = t.message?.replace(Regex("[\\r\\n]+"), " ")?.trim().orEmpty().take(200)
        lastError = "${t.javaClass.simpleName}$reason: $msg".trimEnd(':', ' ')
    }

    private fun mapPairingFailure(t: Throwable): BuiltinShellFailure = when (t) {
        is AdbKeyUnreadableException -> BuiltinShellFailure.KeyUnreadable
        is AdbPairingException -> when (t.reason) {
            AdbPairingException.Reason.WRONG_CODE -> BuiltinShellFailure.WrongCode
            AdbPairingException.Reason.NOT_LOCAL -> BuiltinShellFailure.NotLocal
            AdbPairingException.Reason.CONNECT_FAILED,
            AdbPairingException.Reason.TLS_FAILED,
            AdbPairingException.Reason.PROTOCOL,
            -> BuiltinShellFailure.ConnectFailed
        }
        else -> BuiltinShellFailure.Unknown
    }

    private fun mapConnectFailure(t: Throwable): BuiltinShellFailure = when (t) {
        is AdbKeyUnreadableException -> BuiltinShellFailure.KeyUnreadable
        is AdbConnectionException -> when (t.reason) {
            AdbConnectionException.Reason.UNAUTHORIZED -> BuiltinShellFailure.AuthorizationRevoked
            AdbConnectionException.Reason.NOT_LOCAL -> BuiltinShellFailure.NotLocal
            AdbConnectionException.Reason.CONNECT_FAILED,
            AdbConnectionException.Reason.TLS_FAILED,
            AdbConnectionException.Reason.PROTOCOL,
            -> if (!platform.wifiConnected()) BuiltinShellFailure.NoWifi else BuiltinShellFailure.ConnectFailed
        }
        else -> BuiltinShellFailure.Unknown
    }

    companion object {
        private val RETRYABLE_FAILURES = setOf(
            BuiltinShellFailure.ConnectFailed,
            BuiltinShellFailure.HelperStartFailed,
            BuiltinShellFailure.ShizukuBindFailed,
            BuiltinShellFailure.Unknown,
        )
        private val ROOT_RETRYABLE = setOf(RootStart.Denied, RootStart.NoAnswer, RootStart.NoShellUid)
        private val STOP_PAIRING_REASONS = setOf(
            AdbPairingException.Reason.NOT_LOCAL,
            AdbPairingException.Reason.TLS_FAILED,
            AdbPairingException.Reason.PROTOCOL,
        )
    }
}

object BackoffDelay {
    fun delayAfter(backoff: Backoff, failures: Int): Long? {
        if (failures >= backoff.maxAttempts) return null
        val shift = (failures - 1).coerceIn(0, 10)
        return (backoff.baseMs shl shift).coerceAtMost(backoff.maxMs)
    }
}

/**
 * Shared link to the active helper instance. Releases the last bound instance once on unbind.
 */
class ShellLink<T : Any>(
    private val source: StateFlow<T?>,
    private val scope: CoroutineScope,
    private val release: (T) -> Unit,
    private val need: () -> Unit,
) {
    private val lock = Any()
    private val _shell = MutableStateFlow(source.value)
    val shell: StateFlow<T?> = _shell.asStateFlow()
    private val _dropped = MutableStateFlow(false)
    val dropped: StateFlow<Boolean> = _dropped.asStateFlow()

    private var watchJob: Job? = null
    private var seen = source.value != null
    private var boundValue: T? = source.value
    private var bound = false

    fun bind() {
        synchronized(lock) {
            if (bound) return
            bound = true
            watchJob = scope.launch {
                source.collect { current ->
                    _shell.value = current
                    if (current != null) {
                        seen = true
                        boundValue = current
                        _dropped.value = false
                    } else if (seen) {
                        _dropped.value = true
                        need()
                    }
                }
            }
        }
    }

    fun unbind() {
        val toRelease: T?
        synchronized(lock) {
            if (!bound) return
            bound = false
            watchJob?.cancel()
            watchJob = null
            toRelease = boundValue
            boundValue = null
        }
        toRelease?.let(release)
    }

    fun reconnect() {
        need()
    }
}
