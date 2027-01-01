package com.shlok.ezer.voice

import com.shlok.ezer.voice.LiveVoiceProtocol.string
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The tool calls a service announced while it answered. OpenAI lists them again when the answer is done; some services that
 * speak its protocol do not, and their calls would be lost. Not thread safe.
 */
internal class AnnouncedCalls {
    private val names = HashMap<String, String>()
    private val calls = LinkedHashMap<String, JsonObject>()

    fun observe(frame: JsonObject) {
        val item = frame["item"] as? JsonObject
        if (item != null) {
            if (item.string("type") == "function_call") item.string("call_id")?.let { id -> item.string("name")?.let { names[id] = it } }
            return
        }
        val id = frame.string("call_id") ?: return
        calls[id] = buildJsonObject {
            put("type", "function_call")
            put("call_id", id)
            (frame.string("name") ?: names[id])?.let { put("name", it) }
            put("arguments", frame.string("arguments").orEmpty())
        }
    }

    /** The calls listed in the finished answer's [output], then those it leaves out. */
    fun complete(output: List<JsonObject>): List<JsonObject> {
        val listed = output.filter { it.string("type") == "function_call" }
        val known = listed.mapNotNull { it.string("call_id") }.toSet()
        return (listed + calls.filterKeys { it !in known }.values).also { clear() }
    }

    fun clear() { names.clear(); calls.clear() }
}
