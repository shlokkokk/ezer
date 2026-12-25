package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.CredentialKind
import com.shlok.ezer.core.device.CredentialProbe
import com.shlok.ezer.core.device.DeviceAccess
import com.shlok.ezer.core.device.DeviceAccessPort
import com.shlok.ezer.core.device.DeviceAccessResult
import com.shlok.ezer.core.device.DeviceAccessStore
import com.shlok.ezer.core.device.DeviceCredential
import com.shlok.ezer.core.device.DeviceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Coordinates reading phone lock state, waking the screen, and unlocking with a stored credential.
 * Serializes wake and unlock operations while keeping [state] lock-free.
 */
class PhoneAccessEngine(
    private val port: DeviceAccessPort,
    private val store: DeviceAccessStore,
    private val pollMs: Long = 150L,
    private val waitMs: Long = 5_000L,
    private val monotonicMillis: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val opLock = Mutex()

    /** Reads the current lock/helper state without taking the operation lock. */
    suspend fun state(): DeviceAccessResult {
        val current = readStateSafely()
        return buildResult(
            status = if (current == null) STATUS_DEVICE_UNAVAILABLE else STATUS_STATE,
            state = current,
            enabled = store.enabled,
        )
    }

    /** Wakes the phone screen if off and polls up to [waitMs] until interactive. */
    suspend fun wake(): DeviceAccessResult = opLock.withLock {
        val enabled = store.enabled
        val initial = readStateSafely()
            ?: return@withLock buildResult(STATUS_DEVICE_UNAVAILABLE, null, enabled)
        if (initial.interactive) {
            return@withLock buildResult(STATUS_AWAKE, initial, enabled)
        }
        val woke = wakeAndWait(initial)
        if (woke != null) {
            buildResult(STATUS_AWAKE, woke, enabled)
        } else {
            buildResult(STATUS_WAKE_FAILED, readStateSafely() ?: initial, enabled)
        }
    }

    /** Remote unlock entry using [DeviceAccessStore.enabled] and blocking enforcement. */
    suspend fun unlock(authorized: () -> Boolean = { true }): DeviceAccessResult =
        opLock.withLock { runUnlock(local = false, authorized = authorized) }

    /** Local unlock entry using [DeviceAccessStore.localEnabled]. */
    suspend fun unlockLocal(authorized: () -> Boolean = { true }): DeviceAccessResult =
        opLock.withLock { runUnlock(local = true, authorized = authorized) }

    private suspend fun runUnlock(local: Boolean, authorized: () -> Boolean): DeviceAccessResult {
        val enabled = if (local) store.localEnabled else store.enabled
        if (!enabled || !authorized()) {
            return buildResult(STATUS_DISABLED, null, enabled = false)
        }
        var current = readStateSafely()
            ?: return buildResult(STATUS_DEVICE_UNAVAILABLE, null, enabled)
        if (!current.userUnlocked) {
            return buildResult(STATUS_FIRST_UNLOCK_REQUIRED, current, enabled)
        }
        if (!current.helperAvailable) {
            return buildResult(STATUS_HELPER_UNAVAILABLE, current, enabled)
        }
        if (current.ready) {
            return buildResult(STATUS_UNLOCKED, current, enabled, performedUnlock = false)
        }

        val wokeScreen = !current.interactive
        if (wokeScreen) {
            val woke = wakeAndWait(current)
            if (woke == null) {
                return buildResult(STATUS_WAKE_FAILED, readStateSafely() ?: current, enabled)
            }
            current = woke
            if (current.ready) {
                return buildResult(STATUS_UNLOCKED, current, enabled, performedUnlock = true)
            }
        }

        val budgetDeadline = monotonicMillis() + waitMs
        val diagnostics = ArrayList<String>()

        var openedFromLockscreen = false
        if (current.secure) {
            val showing = stepTimed("credential_showing", diagnostics) { port.credentialShowing() }
            if (!showing) {
                openedFromLockscreen = stepTimed("reveal_credential_from_lockscreen", diagnostics) {
                    port.revealCredentialFromLockscreen(wokeScreen, authorized)
                }
            }
        }

        if (!current.secure || !openedFromLockscreen) {
            val shouldSkipDismiss = current.secure && stepTimed("credential_showing", diagnostics) {
                port.credentialShowing()
            }
            if (!shouldSkipDismiss) {
                val dismissed = stepTimed("dismiss", diagnostics) { port.dismiss() }
                if (!dismissed && !wokeScreen) {
                    return buildResult(
                        STATUS_DISMISS_FAILED,
                        readStateSafely() ?: current,
                        enabled,
                        diagnostics = diagnostics,
                    )
                }
            }
        }

        // Step 6: Wait until ready or secure lock screen shows.
        while (monotonicMillis() < budgetDeadline) {
            if (!isEnabled(local, authorized)) {
                return buildResult(STATUS_DISABLED, current, enabled = false, diagnostics = diagnostics)
            }
            current = readStateSafely()
                ?: return buildResult(STATUS_DEVICE_UNAVAILABLE, null, enabled, diagnostics = diagnostics)
            if (!current.helperAvailable) {
                return buildResult(STATUS_HELPER_UNAVAILABLE, current, enabled, diagnostics = diagnostics)
            }
            if (current.ready) {
                val performed = wokeScreen || !current.secure
                return buildResult(STATUS_UNLOCKED, current, enabled, diagnostics = diagnostics, performedUnlock = performed)
            }
            if (current.secure && current.keyguardShowing) break
            if (wokeScreen) {
                stepTimed("dismiss", diagnostics) { port.dismiss() }
            }
            delay(pollMs)
        }

        if (!current.ready && !current.secure) {
            return buildResult(STATUS_UNLOCK_FAILED, current, enabled, diagnostics = diagnostics)
        }
        if (current.ready) {
            return buildResult(STATUS_UNLOCKED, current, enabled, diagnostics = diagnostics, performedUnlock = wokeScreen || !current.secure)
        }

        // Step 7: Credential checks before lookup.
        if (!local && store.attemptBlocked) {
            return buildResult(STATUS_ATTEMPT_BLOCKED, current, enabled, diagnostics = diagnostics)
        }
        val credential = store.credential()
            ?: return buildResult(STATUS_CREDENTIAL_REQUIRED, current, enabled, diagnostics = diagnostics)

        return credential.use { cred ->
            if (!isValidCredential(cred.kind, cred.value)) {
                return@use buildResult(
                    STATUS_CREDENTIAL_UNAVAILABLE,
                    current,
                    enabled,
                    storedKind = cred.kind,
                    diagnostics = diagnostics,
                )
            }
            val found = findCredentialField(
                local = local,
                authorized = authorized,
                credKind = cred.kind,
                openedFromLockscreen = openedFromLockscreen,
                deadline = budgetDeadline,
                diagnostics = diagnostics,
                initialState = current,
            )
            if (found.earlyResult != null) return@use found.earlyResult
            current = found.state

            if (!found.readyToType) {
                val status = if (current.keyguardShowing && found.detectedKind != null && found.detectedKind != cred.kind) {
                    STATUS_CREDENTIAL_KIND_MISMATCH
                } else {
                    STATUS_UNSUPPORTED_KEYGUARD
                }
                if (!found.everProbed && !current.keyguardShowing) {
                    diagnostics += "keyguard_not_active"
                }
                return@use buildResult(
                    status,
                    current,
                    enabled,
                    storedKind = cred.kind,
                    detectedKind = found.detectedKind,
                    diagnostics = diagnostics,
                )
            }

            if (!isEnabled(local, authorized)) {
                return@use buildResult(STATUS_DISABLED, current, enabled = false, storedKind = cred.kind, diagnostics = diagnostics)
            }
            val reserved = if (local) store.beginLocalAttempt() else store.beginAttempt(cred)
            if (!reserved) {
                return@use buildResult(STATUS_ATTEMPT_BLOCKED, current, enabled, storedKind = cred.kind, diagnostics = diagnostics)
            }
            if (!isEnabled(local, authorized)) {
                // Permission revoked after reservation: reservation stays as required.
                return@use buildResult(STATUS_DISABLED, current, enabled = false, storedKind = cred.kind, diagnostics = diagnostics)
            }

            val typed = port.enter(cred)
            if (!typed) {
                val after = readStateSafely()
                if (after?.ready == true) {
                    store.completeAttempt(cred)
                    return@use buildResult(STATUS_UNLOCKED, after, enabled, storedKind = cred.kind, diagnostics = diagnostics, performedUnlock = false)
                }
                if (port.keysRefused()) {
                    store.releaseAttempt(local)
                    return@use buildResult(DeviceAccess.KEYS_REFUSED, after ?: current, enabled, storedKind = cred.kind, diagnostics = diagnostics)
                }
                return@use buildResult(STATUS_INPUT_FAILED, after ?: current, enabled, storedKind = cred.kind, diagnostics = diagnostics)
            }

            val verifyDeadline = monotonicMillis() + waitMs
            while (monotonicMillis() < verifyDeadline) {
                val after = readStateSafely()
                if (after?.ready == true) {
                    store.completeAttempt(cred)
                    return@use buildResult(STATUS_UNLOCKED, after, enabled, storedKind = cred.kind, diagnostics = diagnostics, performedUnlock = true)
                }
                delay(pollMs)
            }
            buildResult(STATUS_UNLOCK_FAILED, readStateSafely() ?: current, enabled, storedKind = cred.kind, diagnostics = diagnostics)
        }
    }

    private class FieldSearchResult(
        val readyToType: Boolean,
        val state: DeviceState,
        val detectedKind: CredentialKind? = null,
        val everProbed: Boolean = false,
        val earlyResult: DeviceAccessResult? = null,
    )

    private suspend fun findCredentialField(
        local: Boolean,
        authorized: () -> Boolean,
        credKind: CredentialKind,
        openedFromLockscreen: Boolean,
        deadline: Long,
        diagnostics: ArrayList<String>,
        initialState: DeviceState,
    ): FieldSearchResult {
        var current = initialState
        var detectedKind: CredentialKind? = null
        var everProbed = false
        val navSteps = buildList {
            if (openedFromLockscreen) add("dismiss")
            add("reveal_credential_from_lockscreen")
            add("reveal_credential")
            add("reveal_credential_fallback")
        }
        var navIndex = 0
        var lastNavAt = 0L

        while (monotonicMillis() < deadline) {
            if (!isEnabled(local, authorized)) {
                return FieldSearchResult(false, current, detectedKind, everProbed, buildResult(STATUS_DISABLED, current, enabled = false, storedKind = credKind, diagnostics = diagnostics))
            }
            current = readStateSafely()
                ?: return FieldSearchResult(false, initialState, detectedKind, everProbed, buildResult(STATUS_DEVICE_UNAVAILABLE, null, enabled = true, storedKind = credKind, diagnostics = diagnostics))
            if (!current.helperAvailable) {
                return FieldSearchResult(false, current, detectedKind, everProbed, buildResult(STATUS_HELPER_UNAVAILABLE, current, enabled = true, storedKind = credKind, diagnostics = diagnostics))
            }
            if (current.ready) {
                return FieldSearchResult(false, current, detectedKind, everProbed, buildResult(STATUS_UNLOCKED, current, enabled = true, storedKind = credKind, diagnostics = diagnostics, performedUnlock = false))
            }
            if (!current.interactive) {
                break
            }

            val probe: CredentialProbe? = port.probeCredential(credKind)
            if (probe != null) {
                everProbed = true
                if (probe.detectedKind != null) detectedKind = probe.detectedKind
                if (probe.diagnostics.isNotEmpty()) diagnostics += probe.diagnostics
                if (probe.ready) {
                    return FieldSearchResult(true, current, detectedKind, everProbed)
                }
            }

            if (navIndex < navSteps.size) {
                val now = monotonicMillis()
                if (now - lastNavAt >= pollMs) {
                    while (navIndex < navSteps.size) {
                        val step = navSteps[navIndex++]
                        val sent = runNavStep(step, authorized, diagnostics)
                        if (sent) {
                            lastNavAt = monotonicMillis()
                            break
                        }
                    }
                }
            }
            delay(pollMs)
        }
        return FieldSearchResult(false, current, detectedKind, everProbed)
    }

    private suspend fun runNavStep(
        step: String,
        authorized: () -> Boolean,
        diagnostics: MutableList<String>,
    ): Boolean = stepTimed(step, diagnostics) {
        when (step) {
            "dismiss" -> port.dismiss()
            "reveal_credential_from_lockscreen" -> port.revealCredentialFromLockscreen(false, authorized)
            "reveal_credential" -> port.revealCredential()
            "reveal_credential_fallback" -> port.revealCredentialFallback()
            else -> false
        }
    }

    private suspend inline fun stepTimed(
        name: String,
        diagnostics: MutableList<String>,
        crossinline block: suspend () -> Boolean,
    ): Boolean {
        val start = monotonicMillis()
        val sent = block()
        val elapsed = (monotonicMillis() - start).coerceAtLeast(0L)
        diagnostics += "$name[sent=$sent,elapsed_ms=$elapsed,attempts=1]"
        return sent
    }

    private suspend fun wakeAndWait(initial: DeviceState): DeviceState? {
        port.wake()
        val deadline = monotonicMillis() + waitMs
        var latest: DeviceState? = initial
        while (monotonicMillis() < deadline) {
            latest = readStateSafely()
            if (latest?.interactive == true) return latest
            delay(pollMs)
        }
        return null
    }

    private suspend fun readStateSafely(): DeviceState? = try {
        port.state()
    } catch (c: CancellationException) {
        throw c
    } catch (_: Throwable) {
        null
    }

    private fun isEnabled(local: Boolean, authorized: () -> Boolean): Boolean =
        (if (local) store.localEnabled else store.enabled) && authorized()

    private fun buildResult(
        status: String,
        state: DeviceState?,
        enabled: Boolean,
        storedKind: CredentialKind? = null,
        detectedKind: CredentialKind? = null,
        diagnostics: List<String> = emptyList(),
        performedUnlock: Boolean = false,
    ): DeviceAccessResult = DeviceAccessResult(
        status = status,
        state = state,
        enabled = enabled,
        credentialConfigured = store.credentialConfigured,
        attemptBlocked = store.attemptBlocked,
        storedKind = storedKind,
        detectedKind = detectedKind,
        keyguardDiagnostics = diagnostics,
        performedUnlock = performedUnlock,
    )

    companion object {
        const val STATUS_STATE = "state"
        const val STATUS_DEVICE_UNAVAILABLE = "device_unavailable"
        const val STATUS_AWAKE = "awake"
        const val STATUS_WAKE_FAILED = "wake_failed"
        const val STATUS_DISABLED = "disabled"
        const val STATUS_FIRST_UNLOCK_REQUIRED = "first_unlock_required"
        const val STATUS_HELPER_UNAVAILABLE = "helper_unavailable"
        const val STATUS_UNLOCKED = "unlocked"
        const val STATUS_DISMISS_FAILED = "dismiss_failed"
        const val STATUS_UNLOCK_FAILED = "unlock_failed"
        const val STATUS_ATTEMPT_BLOCKED = "attempt_blocked"
        const val STATUS_CREDENTIAL_REQUIRED = "credential_required"
        const val STATUS_CREDENTIAL_UNAVAILABLE = "credential_unavailable"
        const val STATUS_CREDENTIAL_KIND_MISMATCH = "credential_kind_mismatch"
        const val STATUS_UNSUPPORTED_KEYGUARD = "unsupported_keyguard"
        const val STATUS_INPUT_FAILED = "input_failed"

        const val MISMATCH_MESSAGE =
            "Re-enter the credential on the phone using the current lock-screen method (PIN or password)."

        fun isValidCredential(kind: CredentialKind, value: CharArray): Boolean = when (kind) {
            CredentialKind.Pin -> value.size in 4..16 && value.all { it in '0'..'9' }
            CredentialKind.Password -> value.size in 4..64 && value.all { it in ' '..'~' }
        }
    }
}

/** Formats [DeviceAccessResult] as the exact remote tool JSON schema without exposing credentials. */
fun DeviceAccessResult.toAccessJson(): JsonObject = buildJsonObject {
    put("status", status)
    put("enabled", enabled)
    put("credential_configured", credentialConfigured)
    put("attempt_blocked", attemptBlocked)
    storedKind?.let { put("stored_kind", it.name.lowercase()) }
    detectedKind?.let { put("detected_kind", it.name.lowercase()) }
    if (keyguardDiagnostics.isNotEmpty()) {
        put("keyguard_diagnostics", JsonArray(keyguardDiagnostics.map(::JsonPrimitive)))
    }
    if (status == PhoneAccessEngine.STATUS_CREDENTIAL_KIND_MISMATCH) {
        put("message", PhoneAccessEngine.MISMATCH_MESSAGE)
    }
    state?.let { s ->
        put("device", buildJsonObject {
            put("interactive", s.interactive)
            put("keyguard_showing", s.keyguardShowing)
            put("device_locked", s.deviceLocked)
            put("secure", s.secure)
            put("helper_available", s.helperAvailable)
            put("user_unlocked", s.userUnlocked)
            put("ready", s.ready)
        })
    }
}
