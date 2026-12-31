package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.CredentialKind
import com.shlok.ezer.core.device.DeviceAccessResult
import com.shlok.ezer.core.device.DeviceState
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

private const val MISMATCH_HELP =
    "Re-enter the credential on the phone using the current lock-screen method (PIN or password)."

/** The answer of the remote tools. Remote callers rely on these names. */
fun DeviceAccessResult.toAccessJson(): JsonObject {
    val answer = this
    return buildJsonObject {
        put("status", answer.status)
        put("enabled", answer.enabled)
        put("credential_configured", answer.credentialConfigured)
        put("attempt_blocked", answer.attemptBlocked)
        answer.storedKind?.let { put("stored_kind", wire(it)) }
        answer.detectedKind?.let { put("detected_kind", wire(it)) }
        if (answer.keyguardDiagnostics.isNotEmpty()) putJsonArray("keyguard_diagnostics") { answer.keyguardDiagnostics.forEach { add(it) } }
        if (answer.status == PhoneAccessEngine.CREDENTIAL_KIND_MISMATCH) put("message", MISMATCH_HELP)
        answer.state?.let { s -> putJsonObject("device") { fields(s).forEach { (name, on) -> put(name, on) } } }
    }
}

private fun wire(kind: CredentialKind) = kind.name.lowercase()

private fun fields(s: DeviceState) = listOf(
    "interactive" to s.interactive,
    "keyguard_showing" to s.keyguardShowing,
    "device_locked" to s.deviceLocked,
    "secure" to s.secure,
    "helper_available" to s.helperAvailable,
    "user_unlocked" to s.userUnlocked,
    "ready" to s.ready,
)
