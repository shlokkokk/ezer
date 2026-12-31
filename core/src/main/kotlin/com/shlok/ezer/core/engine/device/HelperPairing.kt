package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbPairingException
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.PairingDiscovery
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Looks for the pairing window. Android allows one search at a time, so all of them go through [oneAtATime]. */
internal class PairingWindowSearch(
    private val phone: ShellPhone,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val limitMs: Long,
    private val freshMs: Long,
    private val note: (Throwable) -> Unit,
) {
    private val _shown = MutableStateFlow<PairingDiscovery>(PairingDiscovery.Idle)
    val shown: StateFlow<PairingDiscovery> = _shown.asStateFlow()
    private val oneAtATime = Mutex()
    private val lock = Any()
    private var job: Job? = null
    private var answered: Int? = null
    private var held = false

    /** While a pairing holds the search this does nothing: a second search would keep the pairing waiting for its port. */
    fun start(): Unit = synchronized(lock) {
        if (held) return
        job?.cancel()
        if (answered == null || _shown.value !is PairingDiscovery.Found) _shown.value = PairingDiscovery.Searching
        answered = null
        val next = scope.launch(start = CoroutineStart.LAZY) {
            val ports = oneAtATime.withLock { withTimeoutOrNull(limitMs) { look(limitMs) } }.orEmpty()
            synchronized(lock) {
                if (job === coroutineContext[Job]) _shown.value = found(ports)
            }
        }
        job = next
        next.start()
    }

    fun stop() = synchronized(lock) {
        job?.cancel()
        show(PairingDiscovery.Idle)
    }

    /** After a pairing that was broken off: a window that was found is still there, a search is not. */
    fun rest() = synchronized(lock) { if (_shown.value !is PairingDiscovery.Found) stop() }

    /** Ends the background search and returns when the phone has cleaned it up. The shown port stays. Needs a [release]. */
    suspend fun hold() {
        val running = synchronized(lock) {
            held = true
            if (_shown.value == PairingDiscovery.Searching) _shown.value = PairingDiscovery.Idle
            job.also { job = null }
        }
        running?.cancelAndJoin()
    }

    fun release() = synchronized(lock) { held = false }

    /** One short search of its own, for a pairing that has no port left to try. */
    suspend fun fresh(): List<Int> = oneAtATime.withLock { withTimeoutOrNull(freshMs) { look(freshMs) }.orEmpty() }

    /** The window on [port] is open but refused the code: it stays on show, also while a new search runs. */
    fun keep(port: Int) = synchronized(lock) {
        show(PairingDiscovery.Found(port))
        answered = port
    }

    private fun show(value: PairingDiscovery) {
        job = null
        answered = null
        _shown.value = value
    }

    private suspend fun look(timeoutMs: Long): List<Int> = try {
        withContext(io) { phone.platform.findPairingPorts(timeoutMs) }
    } catch (e: Exception) {
        passOnCancel(e)
        note(e)
        emptyList()
    }

    private fun found(ports: List<Int>): PairingDiscovery =
        if (ports.isEmpty()) PairingDiscovery.Idle else PairingDiscovery.Found(ports.first(), ports.drop(1))
}

/** How one pairing ended; [WrongCode] names the port whose window is still open. */
internal sealed interface PairingEnd {
    data object Paired : PairingEnd
    data class WrongCode(val port: Int) : PairingEnd
    data class Failed(val failure: BuiltinShellFailure) : PairingEnd
}

/** Offers one code to the known windows, then to one freshly found. A wrong code ends it at once: a second try uses up the window. */
internal class CodeOffer(
    private val phone: ShellPhone,
    private val search: PairingWindowSearch,
    private val io: CoroutineDispatcher,
    private val note: (Throwable) -> Unit,
) {
    /** [accepted] runs right after the phone said yes, also when the caller was cancelled meanwhile. */
    suspend fun run(code: String, known: List<Int>, accepted: () -> Unit): PairingEnd {
        val tried = HashSet<Int>()
        for (port in known) if (tried.add(port)) offer(code, port, accepted)?.let { return it }
        for (port in search.fresh()) if (tried.add(port)) offer(code, port, accepted)?.let { return it }
        return PairingEnd.Failed(BuiltinShellFailure.PairingWindowClosed)
    }

    /** Null means nobody answered there, so the next port may be tried. */
    private suspend fun offer(code: String, port: Int, accepted: () -> Unit): PairingEnd? {
        try {
            withContext(io) {
                phone.platform.pair(port, code)
                accepted()
            }
            return PairingEnd.Paired
        } catch (e: Exception) {
            passOnCancel(e)
            note(e)
            if (e is AdbPairingException && e.reason == AdbPairingException.Reason.WRONG_CODE) return PairingEnd.WrongCode(port)
            val failure = ShellFailures.whilePairing(e)
            return if (failure == BuiltinShellFailure.PairingWindowClosed) null else PairingEnd.Failed(failure)
        }
    }
}
