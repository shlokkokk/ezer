package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.device.DeviceAccess
import com.shlok.ezer.core.device.DeviceAccessResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DeviceTools(private val access: DeviceAccess) {
    val tools: List<RemoteTool> = listOf(
        RemoteTool(STATE, "Read device power and lock state.", emptySchema(), readOnly = true),
        RemoteTool(WAKE, "Wake the device screen.", emptySchema(), readOnly = false),
        RemoteTool(UNLOCK, "Unlock the device when enabled in settings.", emptySchema(), readOnly = false),
    )

    suspend fun call(name: String, args: JsonObject): JsonObject {
        if (args.isNotEmpty()) {
            throw RemoteToolError("Unexpected arguments: ${args.keys.joinToString(", ")}")
        }
        val res = when (name) {
            STATE -> access.state()
            WAKE -> access.wake()
            UNLOCK -> access.unlock()
            else -> throw RemoteToolError("Unknown tool: $name")
        }
        return toJson(res)
    }

    private fun toJson(res: DeviceAccessResult): JsonObject = buildJsonObject {
        put("status", res.status)
        put("enabled", res.enabled)
        put("credential_configured", res.credentialConfigured)
        put("attempt_blocked", res.attemptBlocked)
        put("performed_unlock", res.performedUnlock)
        res.state?.let { s ->
            put("interactive", s.interactive)
            put("keyguard_showing", s.keyguardShowing)
            put("device_locked", s.deviceLocked)
            put("secure", s.secure)
            put("helper_available", s.helperAvailable)
            put("user_unlocked", s.userUnlocked)
            put("ready", s.ready)
        }
    }

    private fun emptySchema(): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {})
        put("additionalProperties", false)
    }

    companion object {
        const val STATE = "ezer_device_state"
        const val WAKE = "ezer_wake_device"
        const val UNLOCK = "ezer_unlock_device"
    }
}
