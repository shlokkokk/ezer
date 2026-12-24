package com.shlok.ezer.core.device.shell

import com.shlok.ezer.core.device.adb.AdbConnectionException
import com.shlok.ezer.core.device.adb.AdbKeyUnreadableException
import com.shlok.ezer.core.device.adb.AdbPairingException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

interface BuiltinShellPlatform {
    fun paired(): Boolean
    fun setPaired(paired: Boolean)
    
    fun wirelessDebugging(): Boolean?
    fun wifiConnected(): Boolean
    suspend fun findPairingPorts(timeoutMs: Long): List<Int>
    
    fun pair(port: Int, code: String)
    
    suspend fun launchHelper()
    
    fun stopHelper()
    
    fun forget()
    
    fun usbStarted(): Boolean
    fun setUsbStarted(on: Boolean)
    
    fun rootStart(): RootStart = RootStart.Off
    
    suspend fun launchHelperAsRoot(): SuAnswer? = null
    
    fun setRootAnswer(answer: SuAnswer?) {}
    
    fun requestRootStart(): Boolean = false
    
    fun shizukuState(): ShizukuPlatformState = ShizukuPlatformState.Unavailable
    
    suspend fun launchHelperViaShizuku(): BuiltinShellFailure? = BuiltinShellFailure.ShizukuNotRunning
    
    fun localPortAuthorized(): Boolean = false
    fun setLocalPortAuthorized(on: Boolean) {}
    
    suspend fun launchHelperViaLocalPort() {
        throw AdbConnectionException(AdbConnectionException.Reason.CONNECT_FAILED, "no local adb port")
    }
    
    suspend fun authorizeLocalPort(): Boolean = false
}

data class Backoff(val baseMs: Long = 2_000, val maxMs: Long = 60_000, val maxAttempts: Int = 5) {
    fun delayAfter(failures: Int): Long? {
        if (failures >= maxAttempts) return null
        return (baseMs shl (failures - 1).coerceIn(0, 20)).coerceAtMost(maxMs)
    }
}

object BuiltinShellFailures {
    fun ofPairing(reason: AdbPairingException.Reason) = when (reason) {
        AdbPairingException.Reason.WRONG_CODE -> BuiltinShellFailure.WrongCode
        AdbPairingException.Reason.CONNECT_FAILED -> BuiltinShellFailure.PairingWindowClosed
        AdbPairingException.Reason.TLS_FAILED, AdbPairingException.Reason.PROTOCOL -> BuiltinShellFailure.Unknown
        AdbPairingException.Reason.NOT_LOCAL -> BuiltinShellFailure.NotLocal
    }

    fun ofConnection(reason: AdbConnectionException.Reason) = when (reason) {
        AdbConnectionException.Reason.UNAUTHORIZED -> BuiltinShellFailure.AuthorizationRevoked
        AdbConnectionException.Reason.NOT_LOCAL -> BuiltinShellFailure.NotLocal
        AdbConnectionException.Reason.CONNECT_FAILED,
        AdbConnectionException.Reason.TLS_FAILED,
        AdbConnectionException.Reason.PROTOCOL -> BuiltinShellFailure.ConnectFailed
    }

    
    fun retryable(f: BuiltinShellFailure) = f == BuiltinShellFailure.ConnectFailed ||
        f == BuiltinShellFailure.HelperStartFailed || f == BuiltinShellFailure.ShizukuBindFailed ||
        f == BuiltinShellFailure.Unknown
}

class BuiltinShellEngine(
    private val platform: BuiltinShellPlatform,
    private val helper: StateFlow<Any?>,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val backoff: Backoff = Backoff(),
    private val graceMs: Long = 3_000,
    private val handoffTimeoutMs: Long = 15_000,
    private val discoveryTimeoutMs: Long = 10 * 60_000L,
    private val pairingPortTimeoutMs: Long = 5_000,
    private val autoOn: WirelessDebuggingAutoOn? = null,
) : BuiltinShellControl {
    private val _status = MutableStateFlow(initialStatus())
    override val status: StateFlow<BuiltinShellStatus> = _status.asStateFlow()
    private val _discovery = MutableStateFlow<PairingDiscovery>(PairingDiscovery.Idle)
    override val pairingDiscovery: StateFlow<PairingDiscovery> = _discovery.asStateFlow()

    
    @Volatile var lastError: String? = null
        private set

    private val launchLock = Mutex()
    private var failures = 0
    private var retryJob: Job? = null
    private val pairingLock = Mutex()
    private val discoveryLock = Mutex()
    private var discoveryJob: Job? = null
    private var pendingImmediate = false
    private var started = false

    override val paired: Boolean get() = platform.paired()

    override val shizukuStart: Boolean
        get() = platform.shizukuState().ready

    override val restart: HelperRestart get() = when {
        platform.shizukuState().ready || (!platform.paired() && platform.shizukuState().installed) -> HelperRestart.Shizuku
        platform.paired() -> HelperRestart.Wireless
        platform.localPortAuthorized() -> HelperRestart.LocalPort
        platform.usbStarted() -> HelperRestart.UsbCommand
        else -> HelperRestart.None
    }

    override val rootStart: Boolean get() = platform.rootStart() == RootStart.Ready

    
    private fun selfStart(): Boolean = platform.shizukuState().ready || rootStart || adbStart()

    
    private fun adbStart(): Boolean = platform.paired() || platform.localPortAuthorized()

    
    private var localPortAuthorization: Job? = null

    
    private fun askLocalPort() {
        if (localPortAuthorization?.isCompleted == false || platform.paired() || platform.localPortAuthorized()) return
        if (platform.rootStart() != RootStart.Off) return
        localPortAuthorization = scope.launch {
            val ok = runCatching { withContext(io) { platform.authorizeLocalPort() } }.getOrDefault(false)
            if (ok) platform.setLocalPortAuthorized(true)
        }
    }

    private fun initialStatus(): BuiltinShellStatus = when {
        helper.value != null -> BuiltinShellStatus.Running
        selfStart() -> BuiltinShellStatus.Connecting
        platform.usbStarted() -> BuiltinShellStatus.Connecting
        else -> idleStatus()
    }

    
    private fun idleStatus(): BuiltinShellStatus =
        if (!platform.paired() && platform.rootStart() == RootStart.Off && !platform.usbStarted() && platform.shizukuState().installed) {
            BuiltinShellStatus.Failed(platform.shizukuState().failure())
        } else {
            wirelessOrRootIdleStatus()
        }

    private fun wirelessOrRootIdleStatus(): BuiltinShellStatus {
        platform.rootStart().failure?.let { return BuiltinShellStatus.Failed(it) }
        return if (platform.usbStarted()) BuiltinShellStatus.Failed(BuiltinShellFailure.UsbHelperStopped) else BuiltinShellStatus.NotPaired
    }

    
    @Synchronized
    fun start() {
        if (started) return
        started = true
        var first = true
        scope.launch {
            helper.collect { h ->
                if (h != null) {
                    synchronized(this@BuiltinShellEngine) {
                        failures = 0
                        // A start that is running ends by itself. Shizuku with root still has to change to a helper without it.
                        if (!launchLock.isLocked) retryJob?.cancel()
                        pendingImmediate = false
                    }
                    lastError = null
                    autoOn?.reset()
                    if (!platform.paired() && platform.rootStart() == RootStart.Off && !shizukuStart) {
                        platform.setUsbStarted(true)
                        askLocalPort()
                    }
                    _status.value = BuiltinShellStatus.Running
                } else if (!selfStart()) {
                    if (platform.usbStarted()) {
                        _status.value = BuiltinShellStatus.Connecting
                        schedule(graceMs)
                    } else {
                        _status.value = idleStatus()
                    }
                } else {
                    if (_status.value == BuiltinShellStatus.Running) _status.value = BuiltinShellStatus.Connecting
                    val alreadyImmediate = synchronized(this@BuiltinShellEngine) { pendingImmediate && retryJob?.isActive == true }
                    if (!alreadyImmediate) {
                        schedule(if (first) (if (shizukuStart) 0L else graceMs) else backoff.baseMs)
                    }
                }
                first = false
            }
        }
    }

    
    fun need() {
        if (helper.value != null || !selfStart()) return
        synchronized(this) { if (retryJob?.isActive == true) return }
        if (launchLock.isLocked) return
        schedule(0)
    }

    
    fun rootChanged() {
        if (helper.value != null) return
        synchronized(this) {
            failures = 0
            retryJob?.cancel()
            retryJob = null
            pendingImmediate = false
        }
        if (selfStart()) schedule(0) else _status.value = idleStatus()
    }

    
    fun shizukuChanged() {
        synchronized(this) {
            failures = 0
            retryJob?.cancel()
            retryJob = null
            pendingImmediate = false
        }
        if (helper.value != null) return
        if (selfStart()) schedule(0) else _status.value = idleStatus()
    }

    
    fun wirelessDebuggingChanged() {
        if (helper.value != null || !platform.paired() || rootStart) return
        if (autoOn?.writing == true) return
        if (platform.wirelessDebugging() == false) {
            if (!shizukuStart) _status.value = offStatus()
            return
        }
        autoOn?.reset()
        synchronized(this) { failures = 0 }
        schedule(0)
    }

    
    fun wifiAvailable() {
        autoOn?.reset()
        val s = _status.value
        val off = s == BuiltinShellStatus.WirelessDebuggingOff || s == BuiltinShellStatus.Failed(BuiltinShellFailure.WifiNotAllowed)
        if (s != BuiltinShellStatus.Failed(BuiltinShellFailure.NoWifi) && !(autoOn != null && off)) return
        synchronized(this) { failures = 0 }
        schedule(0)
    }

    
    private fun offStatus(): BuiltinShellStatus =
        if (autoOn?.blocked?.value == AutoOnBlock.NotAllowedHere) BuiltinShellStatus.Failed(BuiltinShellFailure.WifiNotAllowed)
        else BuiltinShellStatus.WirelessDebuggingOff

    
    private suspend fun turnOnWirelessDebugging(): Boolean {
        val auto = autoOn ?: return false.also { _status.value = offStatus() }
        when (val g = auto.gate(platform.wifiConnected())) {
            AutoOnGate.Act -> {
                _status.value = BuiltinShellStatus.Connecting
                if (withContext(io) { auto.turnOn() }) return true
            }
            is AutoOnGate.Wait -> synchronized(this) {
                retryJob = scope.launch {
                    delay(g.ms)
                    launchOnce()
                }
            }
            is AutoOnGate.Skip -> Unit
        }
        _status.value = offStatus()
        return false
    }

    @Synchronized
    private fun schedule(delayMs: Long) {
        pendingImmediate = delayMs == 0L
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(delayMs)
            launchOnce()
        }
    }

    
    private suspend fun launchOnce(): Unit = launchLock.withLock { launchSteps() }

    private suspend fun launchSteps() {
        synchronized(this) { pendingImmediate = false }
        if (helper.value != null) return
        if (platform.shizukuState().ready) {
            _status.value = BuiltinShellStatus.Connecting
            val failure = attemptShizuku()
            if (failure == null) {
                lastError = null
                _status.value = BuiltinShellStatus.Running
                return
            }
            if (!rootStart && !adbStart()) {
                failed(failure)
                return
            }
        }
        if (rootStart) {
            _status.value = BuiltinShellStatus.Connecting
            val failure = attemptRoot()
            if (failure == null) {
                lastError = null
                _status.value = BuiltinShellStatus.Running
                return
            }
            if (!adbStart()) {
                failed(failure)
                return
            }
        }
        if (platform.localPortAuthorized()) {
            _status.value = BuiltinShellStatus.Connecting
            val failure = attemptLocalPort()
            if (failure == null) {
                lastError = null
                _status.value = BuiltinShellStatus.Running
                return
            }
            if (!platform.paired()) {
                failed(failure)
                return
            }
        }
        if (!platform.paired()) {
            _status.value = idleStatus()
            return
        }
        if (platform.wirelessDebugging() == false && !turnOnWirelessDebugging()) return
        _status.value = BuiltinShellStatus.Connecting
        val failure = attempt()
        if (failure == null) {
            lastError = null
            _status.value = BuiltinShellStatus.Running
            return
        }
        failed(failure)
    }

    
    private fun failed(failure: BuiltinShellFailure) {
        _status.value = BuiltinShellStatus.Failed(failure)
        val next = synchronized(this) { ++failures }
        if (BuiltinShellFailures.retryable(failure)) backoff.delayAfter(next)?.let { d ->
            synchronized(this) {
                retryJob = scope.launch {
                    delay(d)
                    launchOnce()
                }
            }
        }
    }

    
    private suspend fun attemptShizuku(): BuiltinShellFailure? {
        val failure = try {
            withContext(io) { platform.launchHelperViaShizuku() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = describe(e)
            return BuiltinShellFailure.ShizukuBindFailed
        }
        if (failure != null) {
            lastError = "shizuku: ${failure.name}"
            return failure
        }
        if (withTimeoutOrNull(handoffTimeoutMs) { helper.first { it != null } } != null) return null
        runCatching { platform.stopHelper() }
        lastError = "helper handoff timed out (shizuku)"
        return BuiltinShellFailure.ShizukuBindFailed
    }

    
    private suspend fun attemptRoot(): BuiltinShellFailure? {
        val answer = try {
            withContext(io) { platform.launchHelperAsRoot() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = describe(e)
            return BuiltinShellFailure.Unknown
        } ?: return BuiltinShellFailure.RootUnavailable.also { lastError = "su not found" }
        platform.setRootAnswer(answer)
        return when (answer) {
            SuAnswer.Granted ->
                if (withTimeoutOrNull(handoffTimeoutMs) { helper.first { it != null } } != null) null
                else BuiltinShellFailure.HelperStartFailed.also { lastError = "helper handoff timed out (root)" }
            SuAnswer.Denied -> BuiltinShellFailure.RootDenied.also { lastError = "su denied" }
            SuAnswer.NoAnswer -> BuiltinShellFailure.RootNoAnswer.also { lastError = "su did not answer" }
            SuAnswer.WrongUid -> BuiltinShellFailure.RootNoShellUid.also { lastError = "su cannot switch to the shell uid" }
        }
    }

    
    private suspend fun attemptLocalPort(): BuiltinShellFailure? = try {
        withContext(io) { platform.launchHelperViaLocalPort() }
        if (withTimeoutOrNull(handoffTimeoutMs) { helper.first { it != null } } != null) null
        else BuiltinShellFailure.HelperStartFailed.also { lastError = "helper handoff timed out (local port)" }
    } catch (e: CancellationException) {
        throw e
    } catch (e: AdbConnectionException) {
        lastError = "local port: " + describe(e)
        if (e.reason == AdbConnectionException.Reason.UNAUTHORIZED) platform.setLocalPortAuthorized(false)
        if (e.reason == AdbConnectionException.Reason.UNAUTHORIZED || e.reason == AdbConnectionException.Reason.CONNECT_FAILED) {
            BuiltinShellFailure.UsbHelperStopped
        } else {
            BuiltinShellFailures.ofConnection(e.reason)
        }
    } catch (e: Exception) {
        lastError = "local port: " + describe(e)
        BuiltinShellFailure.Unknown
    }

    private suspend fun attempt(): BuiltinShellFailure? = try {
        withContext(io) { platform.launchHelper() }
        if (withTimeoutOrNull(handoffTimeoutMs) { helper.first { it != null } } != null) null
        else BuiltinShellFailure.HelperStartFailed.also { lastError = "helper handoff timed out" }
    } catch (e: CancellationException) {
        throw e
    } catch (e: AdbConnectionException) {
        lastError = describe(e)
        val f = BuiltinShellFailures.ofConnection(e.reason)
        if (f == BuiltinShellFailure.ConnectFailed && !platform.wifiConnected()) BuiltinShellFailure.NoWifi else f
    } catch (e: AdbKeyUnreadableException) {
        lastError = describe(e)
        BuiltinShellFailure.KeyUnreadable
    } catch (e: Exception) {
        lastError = describe(e)
        BuiltinShellFailure.Unknown
    }

    private fun describe(e: Exception): String =
        e.javaClass.simpleName + ((e as? AdbConnectionException)?.reason?.let { "($it)" } ?: (e as? AdbPairingException)?.reason?.let { "($it)" } ?: "") +
            (e.message?.let { ": " + it.take(200) } ?: "")

    override fun startDiscovery() {
        synchronized(this) {
            if (pairingLock.isLocked) return
            val answered = (_discovery.value as? PairingDiscovery.Found)
                ?.takeIf { _status.value == BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode) }
            discoveryJob?.cancel()
            if (answered == null) _discovery.value = PairingDiscovery.Searching
            discoveryJob = scope.launch {
                val ports = findPairingPorts(discoveryTimeoutMs)
                synchronized(this@BuiltinShellEngine) {
                    ensureActive()
                    _discovery.value = ports.firstOrNull()?.let { PairingDiscovery.Found(it, ports.drop(1)) }
                        ?: answered ?: PairingDiscovery.Idle
                }
            }
        }
    }

    private suspend fun findPairingPorts(timeoutMs: Long): List<Int> = discoveryLock.withLock {
        withContext(io) { platform.findPairingPorts(timeoutMs) }
    }

    override fun stopDiscovery() {
        synchronized(this) {
            discoveryJob?.cancel()
            discoveryJob = null
            _discovery.value = PairingDiscovery.Idle
        }
    }

    override suspend fun startPairing(code: String, port: Int?) {
        if (!pairingLock.tryLock()) return
        try {
            val previousStatus = _status.getAndUpdate { BuiltinShellStatus.Connecting }
            val candidates = synchronized(this) {
                val found = _discovery.value as? PairingDiscovery.Found
                stopDiscovery()
                listOfNotNull(port, found?.port) + found?.otherPorts.orEmpty()
            }
            try {
                pairWithFallback(code, candidates)
            } catch (e: CancellationException) {
                _status.compareAndSet(BuiltinShellStatus.Connecting, previousStatus)
                throw e
            } catch (e: Exception) {
                val wrongCode = e as? WrongCodeAtPort
                val error = wrongCode?.error ?: e
                lastError = describe(error)
                val failure = (error as? AdbPairingException)?.let { BuiltinShellFailures.ofPairing(it.reason) }
                    ?: BuiltinShellFailure.Unknown
                synchronized(this) {
                    if (wrongCode != null) _discovery.value = PairingDiscovery.Found(wrongCode.port)
                    _status.value = BuiltinShellStatus.Failed(failure)
                }
                return
            }
            platform.setPaired(true)
            retry()
        } finally {
            pairingLock.unlock()
        }
    }

    private class WrongCodeAtPort(val port: Int, val error: AdbPairingException) : Exception(error)

    
    private suspend fun pairWithFallback(code: String, candidates: List<Int>): Unit = withContext(io) {
        val tried = HashSet<Int>()
        var connectionFailure: AdbPairingException? = null
        fun tryPorts(ports: List<Int>): Boolean {
            for (port in ports) {
                ensureActive()
                if (port !in 1..65535 || !tried.add(port)) continue
                try {
                    platform.pair(port, code)
                    return true
                } catch (e: AdbPairingException) {
                    when (e.reason) {
                        AdbPairingException.Reason.WRONG_CODE -> throw WrongCodeAtPort(port, e)
                        AdbPairingException.Reason.CONNECT_FAILED -> connectionFailure = e
                        else -> throw e
                    }
                }
            }
            return false
        }
        if (tryPorts(candidates)) return@withContext
        if (tryPorts(findPairingPorts(pairingPortTimeoutMs))) return@withContext
        throw connectionFailure ?: AdbPairingException(AdbPairingException.Reason.CONNECT_FAILED, "pairing port not found")
    }

    override suspend fun retry() {
        synchronized(this) {
            failures = 0
            retryJob?.cancel()
            retryJob = null
            pendingImmediate = false
        }
        val s = _status.value
        if (s is BuiltinShellStatus.Failed && s.reason in ROOT_ASKABLE) {
            if (platform.requestRootStart()) {
                _status.value = BuiltinShellStatus.Connecting
                return
            }
            platform.setRootAnswer(null)
        }
        autoOn?.reset()
        if (helper.value != null) {
            _status.value = BuiltinShellStatus.Running
            return
        }
        launchOnce()
    }

    override suspend fun unpair() {
        synchronized(this) {
            retryJob?.cancel()
            retryJob = null
            pendingImmediate = false
        }
        launchLock.withLock {
            withContext(io) {
                platform.setUsbStarted(false)
                runCatching { platform.stopHelper() }
                platform.forget()
            }
            platform.setPaired(false)
            _status.value = BuiltinShellStatus.NotPaired
        }
    }

    private companion object {
        
        val ROOT_ASKABLE = setOf(BuiltinShellFailure.RootDenied, BuiltinShellFailure.RootNoAnswer, BuiltinShellFailure.RootNoShellUid)
    }
}
