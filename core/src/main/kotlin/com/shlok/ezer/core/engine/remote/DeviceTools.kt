package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.engine.device.PhoneAccessEngine
import com.shlok.ezer.core.engine.device.toAccessJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DeviceTools(private val access: PhoneAccessEngine) {
    val tools: List<RemoteTool> = listOf(
        RemoteTool(STATE, "Read phone screen/lock state and whether local remote-unlock permission is enabled. No credentials are returned.", emptySchema(), readOnly = true),
        RemoteTool(WAKE, "Wake the main phone screen. Requires the phone's remote wake/unlock setting. Does not unlock it.", emptySchema(), readOnly = false),
        RemoteTool(UNLOCK, "Wake and unlock the phone using only permission and credentials configured locally on the phone. " +
            "Call before ezer_run_task, or when a task is paused because the phone is locked. A failed credential attempt blocks further attempts until reconfigured on the phone. " +
            "Cannot approve payments or bypass authentication.", emptySchema(), readOnly = false),
    )

    suspend fun call(name: String, args: JsonObject): JsonObject {
        if (args.isNotEmpty()) {
            throw RemoteToolError("Device tools accept no arguments; configure credentials on the phone.")
        }
        val res = when (name) {
            STATE -> access.state()
            WAKE -> access.wake()
            UNLOCK -> access.unlock()
            else -> throw RemoteToolError("Unknown tool: $name")
        }
        return res.toAccessJson()
    }

    private fun emptySchema(): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {})
        put("required", buildJsonArray {})
        put("additionalProperties", false)
    }

    companion object {
        const val STATE = "ezer_device_state"
        const val WAKE = "ezer_wake_device"
        const val UNLOCK = "ezer_unlock_device"
    }
}
