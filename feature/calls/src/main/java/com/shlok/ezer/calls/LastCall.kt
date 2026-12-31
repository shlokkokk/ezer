package com.shlok.ezer.calls

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What a task may say about the call before: whether anybody was there, never what was said. */
internal data class LastCall(
    val callId: String,
    val number: String?,
    val direction: CallDirection,
    val result: CallText,
    val connected: Boolean,
    val seconds: Long?,
    val spoke: Boolean,
) {
    fun json(): JsonObject = buildJsonObject {
        put("call_id", callId)
        number?.let { put("number", it) }
        put("direction", direction.name.lowercase())
        put("result", result.model)
        put("connected", connected)
        if (connected) seconds?.let { put("seconds", it) }
        put("other_party_spoke", spoke)
    }
}
