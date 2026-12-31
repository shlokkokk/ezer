package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.CredentialKind
import com.shlok.ezer.core.device.CredentialProbe
import com.shlok.ezer.core.device.DeviceAccessPort
import com.shlok.ezer.core.device.DeviceAccessResult
import com.shlok.ezer.core.device.DeviceAccessStore
import com.shlok.ezer.core.device.DeviceCredential
import com.shlok.ezer.core.device.DeviceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Reads, wakes and unlocks the phone. One unlock is one [Unlock] object that walks through the steps in order; the
 * first step with an answer ends it. A credential is typed at most once, only after the attempt is reserved, and wiped
 * on every way out.
 */
class PhoneAccessEngine(
    private val port: DeviceAccessPort,
    private val store: DeviceAccessStore,
    private val pollMs: Long = 150L,
    private val waitMs: Long = 5_000L,
    private val monotonicMillis: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val oneAtATime = Mutex()
    /** Settings that cannot be read allow nothing. */
    private val remoteOn: Boolean get() = careful(false) { store.enabled }

    suspend fun state(): DeviceAccessResult {
        val state = read()
        return result(if (state == null) DEVICE_UNAVAILABLE else STATE, state, remoteOn)
    }

    suspend fun wake(): DeviceAccessResult = oneAtATime.withLock {
        val before = read()
        val obstacle = obstacle(remoteOn, before)
        if (obstacle != null) return@withLock result(obstacle, before, remoteOn)
        if (before?.interactive == true) return@withLock result(AWAKE, before, remoteOn)
        val after = wakeUp()
        result(if (after?.interactive == true) AWAKE else WAKE_FAILED, after, remoteOn)
    }

    /** For a remote caller: a failed attempt blocks further ones until the user enters the credential again. */
    suspend fun unlock(authorized: () -> Boolean = { true }): DeviceAccessResult =
        oneAtATime.withLock { Unlock(local = false, authorized).run() }

    suspend fun unlockLocal(authorized: () -> Boolean = { true }): DeviceAccessResult =
        oneAtATime.withLock { Unlock(local = true, authorized).run() }

    private inner class Unlock(private val local: Boolean, private val authorized: () -> Boolean) {
        private var state: DeviceState? = null
        private var woken = false
        private var kind: CredentialKind? = null
        private var seenKind: CredentialKind? = null
        private var credentialPage = false
        /** Without a lock, or with one that a trusted place keeps open, our dismiss alone opens the phone. */
        private var dismissOpens = false
        private val steps = KeyguardSteps(monotonicMillis)
        private var fieldNotes: List<String> = emptyList()

        private val allowed: Boolean get() = (if (local) careful(false) { store.localEnabled } else remoteOn) && careful(false, authorized)

        /** The notes explain a failure on the lock screen, and only a wrong kind of field names the kinds. */
        private fun end(status: String, ours: Boolean = false, notes: List<String> = steps.notes() + fieldNotes): DeviceAccessResult {
            val kinds = status == CREDENTIAL_KIND_MISMATCH
            return result(
                status, state, remoteOn, kind.takeIf { kinds }, seenKind.takeIf { kinds },
                if (status in EXPLAINED) notes else emptyList(), ours,
            )
        }

        suspend fun run(): DeviceAccessResult {
            state = read()
            obstacle(allowed, state)?.let { return end(it) }
            if (state?.ready == true) return end(UNLOCKED)
            if (state?.interactive != true) {
                woken = true
                state = wakeUp { !allowed }
                if (!allowed) return end(DISABLED)
                if (state?.interactive != true) return end(WAKE_FAILED)
            }
            // One budget for all of the way to the entry field, whatever the calls to the phone take.
            val deadline = monotonicMillis() + waitMs
            return openLockScreen(deadline) ?: withCredential(deadline)
        }

        /** Null when a secure lock screen stands there and wants the credential. */
        private suspend fun openLockScreen(deadline: Long): DeviceAccessResult? {
            val before = state
            dismissOpens = before?.secure == false || before?.deviceLocked == false
            if (before?.ready != true && before?.secure == true) {
                credentialPage = steps.take(SHOWING) { port.credentialShowing() }
                if (!credentialPage) steps.take(FROM_LOCKSCREEN) { port.revealCredentialFromLockscreen(woken, authorized) }
            }
            var dismissed = credentialPage || steps.sent(FROM_LOCKSCREEN)
            while (!dismissed && state?.ready != true && monotonicMillis() < deadline) {
                if (!allowed) return end(DISABLED)
                dismissed = steps.take(DISMISS) { port.dismiss() }
                if (dismissed || !woken) break
                delay(pollMs)
                read()?.let { state = it }
            }
            if (!dismissed) {
                // A dismiss may say no and still have opened the phone.
                state = read() ?: state
                if (state?.ready != true) return end(DISMISS_FAILED)
            }
            while (true) {
                state = read()
                val now = state
                val ours = now?.ready == true && (woken || dismissOpens)
                // Not allowed any more, but what we opened must still be locked again.
                if (!allowed) return end(DISABLED, ours)
                if (now?.ready == true) return end(UNLOCKED, ours)
                if (now != null && now.secure && now.keyguardShowing) return null
                if (monotonicMillis() >= deadline) return if (now?.secure == true) null else end(UNLOCK_FAILED)
                delay(pollMs)
            }
        }

        private suspend fun withCredential(deadline: Long): DeviceAccessResult {
            if (!local && careful(true) { store.attemptBlocked }) return end(ATTEMPT_BLOCKED)
            val credential = try {
                store.credential()
            } catch (e: Exception) {
                passOnCancel(e)
                return end(CREDENTIAL_UNAVAILABLE)
            } ?: return end(CREDENTIAL_REQUIRED)
            return credential.use {
                if (!isValidCredential(it.kind, it.value)) return@use end(CREDENTIAL_UNAVAILABLE)
                kind = it.kind
                findField(it.kind, deadline) ?: type(it)
            }
        }

        /** Null when the entry field for [wanted] is there and has the focus. */
        private suspend fun findField(wanted: CredentialKind, deadline: Long): DeviceAccessResult? {
            val ways = ArrayDeque<Pair<String, suspend () -> Boolean>>()
            if (!credentialPage) {
                if (steps.sent(FROM_LOCKSCREEN)) ways += DISMISS to { port.dismiss() }
                ways += FROM_LOCKSCREEN to { port.revealCredentialFromLockscreen(false, authorized) }
                ways += SWIPE to { port.revealCredential() }
                ways += TAP to { port.revealCredentialFallback() }
            }
            var looked = false
            // The page needs a moment to appear, and somebody may just be unlocking the phone by hand.
            var nextWayAt = monotonicMillis() + pollMs
            while (true) {
                state = read() ?: state
                val now = state
                when {
                    !allowed -> return end(DISABLED)
                    now == null -> return end(DEVICE_UNAVAILABLE)
                    now.ready -> return end(UNLOCKED, ours = dismissOpens)
                    !now.helperAvailable -> return end(HELPER_UNAVAILABLE)
                    !now.interactive -> break
                }
                if (monotonicMillis() >= deadline) break
                val seen = careful<CredentialProbe?>(null) { port.probeCredential(wanted) }
                if (seen != null) {
                    looked = true
                    seenKind = seen.detectedKind
                    fieldNotes = seen.diagnostics
                    // An answer from after the end of the budget is too old to act on.
                    if (seen.ready && monotonicMillis() <= deadline) return null
                    if (ways.isNotEmpty() && monotonicMillis() >= nextWayAt && stillLocked()) {
                        while (monotonicMillis() < deadline) {
                            val (name, go) = ways.removeFirstOrNull() ?: break
                            if (!allowed) return end(DISABLED)
                            if (steps.take(name, go)) break
                        }
                        nextWayAt = monotonicMillis() + pollMs
                    }
                }
                delay(minOf(pollMs, maxOf(deadline - monotonicMillis(), 0L)))
            }
            val now = state
            val active = now != null && now.interactive && now.keyguardShowing
            if (!looked && !active) fieldNotes = listOf("keyguard_not_active")
            val other = seenKind
            return end(if (active && now.deviceLocked && other != null && other != wanted) CREDENTIAL_KIND_MISMATCH else UNSUPPORTED_KEYGUARD)
        }

        /** A swipe on an open phone would land in the app of the user. */
        private suspend fun stillLocked(): Boolean {
            val now = read() ?: return false
            return !now.ready && now.interactive
        }

        /** The only place that types. Between the reservation and the typing nothing may give it back. */
        private suspend fun type(credential: DeviceCredential): DeviceAccessResult {
            if (!allowed) return end(DISABLED)
            val reserved = careful(false) { if (local) store.beginLocalAttempt() else store.beginAttempt(credential) }
            if (!reserved) return end(ATTEMPT_BLOCKED)
            if (!allowed) return end(DISABLED)
            val typed = careful(false) { port.enter(credential) }
            state = if (typed) awaitReady() else read() ?: state
            if (state?.ready == true) {
                careful(Unit) { store.completeAttempt(credential) }
                // Some phones take a PIN without Enter and report a failure. It was still our typing that opened them.
                return end(UNLOCKED, ours = true)
            }
            // It may still open after the wait, and then it was us. Who locks again sees when it stayed locked.
            if (typed) return end(UNLOCK_FAILED, ours = true)
            if (!careful(false) { port.keysRefused() }) return end(INPUT_FAILED)
            careful(Unit) { store.releaseAttempt(local) }
            return end(KEYS_REFUSED)
        }
    }

    /** Why nothing may be sent at all, in the order the callers rely on. */
    private fun obstacle(allowed: Boolean, state: DeviceState?): String? = when {
        !allowed -> DISABLED
        state == null -> DEVICE_UNAVAILABLE
        !state.userUnlocked -> FIRST_UNLOCK_REQUIRED
        !state.helperAvailable -> HELPER_UNAVAILABLE
        else -> null
    }

    /** Waits until the screen is on, or no longer than [stop] allows. */
    private suspend fun wakeUp(stop: () -> Boolean = { false }): DeviceState? {
        careful(false) { port.wake() }
        return poll { it.interactive || stop() }
    }

    private suspend fun awaitReady(): DeviceState? = poll { it.ready }

    /** The last state that could be read within the wait. */
    private suspend fun poll(done: (DeviceState) -> Boolean): DeviceState? {
        val deadline = monotonicMillis() + waitMs
        var last: DeviceState? = null
        while (true) {
            last = read() ?: last
            if (last?.let(done) == true || monotonicMillis() >= deadline) return last
            delay(pollMs)
        }
    }

    private suspend fun read(): DeviceState? = careful(null) { port.state() }

    private fun result(
        status: String,
        state: DeviceState?,
        enabled: Boolean,
        stored: CredentialKind? = null,
        seen: CredentialKind? = null,
        notes: List<String> = emptyList(),
        ours: Boolean = false,
    ) = DeviceAccessResult(
        status, state, enabled, careful(false) { store.credentialConfigured }, careful(true) { store.attemptBlocked }, stored, seen, notes, performedUnlock = ours,
    )

    companion object {
        const val STATE = "state"
        const val DEVICE_UNAVAILABLE = "device_unavailable"
        const val AWAKE = "awake"
        const val WAKE_FAILED = "wake_failed"
        const val DISABLED = "disabled"
        const val FIRST_UNLOCK_REQUIRED = "first_unlock_required"
        const val HELPER_UNAVAILABLE = "helper_unavailable"
        const val UNLOCKED = "unlocked"
        const val DISMISS_FAILED = "dismiss_failed"
        const val UNLOCK_FAILED = "unlock_failed"
        const val ATTEMPT_BLOCKED = "attempt_blocked"
        const val CREDENTIAL_REQUIRED = "credential_required"
        const val CREDENTIAL_UNAVAILABLE = "credential_unavailable"
        const val CREDENTIAL_KIND_MISMATCH = "credential_kind_mismatch"
        const val UNSUPPORTED_KEYGUARD = "unsupported_keyguard"
        const val INPUT_FAILED = "input_failed"
        const val KEYS_REFUSED = "key_inject_denied"

        private val EXPLAINED = setOf(DISMISS_FAILED, UNSUPPORTED_KEYGUARD, CREDENTIAL_KIND_MISMATCH)

        private const val SHOWING = "credential_showing"
        private const val FROM_LOCKSCREEN = "reveal_credential_from_lockscreen"
        private const val DISMISS = "dismiss"
        private const val SWIPE = "reveal_credential"
        private const val TAP = "reveal_credential_fallback"

        fun isValidCredential(kind: CredentialKind, value: CharArray): Boolean = when (kind) {
            CredentialKind.Pin -> value.size in 4..16 && value.all { it in '0'..'9' }
            CredentialKind.Password -> value.size in 4..64 && value.all { it in ' '..'~' }
        }
    }
}

/** The navigation on the lock screen and what each kind of step did. Holds names and numbers only. */
private class KeyguardSteps(private val clock: () -> Long) {
    private class Note(var sent: Boolean, var elapsedMs: Long, var attempts: Int)

    private val taken = LinkedHashMap<String, Note>()

    fun sent(name: String): Boolean = taken[name]?.sent == true

    suspend fun take(name: String, go: suspend () -> Boolean): Boolean {
        val since = clock()
        val sent = careful(false) { go() }
        val note = taken.getOrPut(name) { Note(false, 0, 0) }
        note.sent = sent
        note.elapsedMs = clock() - since
        note.attempts++
        return sent
    }

    fun notes(): List<String> = taken.map { (name, n) -> "$name[sent=${n.sent},elapsed_ms=${n.elapsedMs},attempts=${n.attempts}]" }
}

/** A call to the phone or the settings that breaks counts as [fallback]. Only a cancel goes through. */
private inline fun <T> careful(fallback: T, call: () -> T): T = try {
    call()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    fallback
}
