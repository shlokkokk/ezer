package com.shlok.ezer.voice

import com.shlok.ezer.voice.LiveVoiceProtocol.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The tool calls of one live conversation. Every call is carried out once at most. Not thread safe. */
internal class GeminiLiveCalls(private val config: LiveVoiceConfig) {
    /** [answers] go back to the service; for [late] ones it no longer waits. */
    class Batch(val answers: List<GeminiLiveProtocol.ToolAnswer>, val late: List<GeminiLiveProtocol.ToolAnswer>)

    private class Call(val id: String, val name: String) {
        var result: JsonObject? = null
        var wanted = true
    }

    private val seen = HashSet<String>()
    private val open = ArrayDeque<List<Call>>()

    /** The service waits for a result. */
    val waiting get() = open.any { batch -> batch.any { it.wanted } }

    /** The calls to carry out, or null when the message makes no sense. */
    fun take(frames: JsonArray): List<LiveVoiceEvent.FunctionCall>? {
        if (!config.enablePhoneDtmf && !config.agentTools) return null
        if (frames.size !in 1..LiveVoiceProtocol.MAX_FUNCTION_BATCH) return null
        val parsed = frames.map { element ->
            val frame = element as? JsonObject ?: return null
            val id = frame.string("id")?.takeIf(LiveVoiceProtocol::validCallId) ?: return null
            val name = frame.string("name") ?: return null
            Triple(id, name, frame["args"] as? JsonObject ?: JsonObject(emptyMap()))
        }.filter { it.first !in seen }.distinctBy { it.first }
        if (parsed.isEmpty()) return emptyList()
        if (seen.size + parsed.size > LiveVoiceProtocol.MAX_FUNCTION_CALLS) return null
        val batch = parsed.map { (id, name, _) -> Call(id, name) }
        open.addLast(batch)
        return parsed.mapIndexedNotNull { at, (id, name, args) ->
            seen += id
            val error = problem(name, args)
            if (error == null) LiveVoiceEvent.FunctionCall(id, name, args)
            else { batch[at].result = buildJsonObject { put("ok", false); put("error", error) }; null }
        }
    }

    private fun problem(name: String, args: JsonObject): String? {
        val fits = args.toString().length <= LiveVoiceProtocol.maxArgumentCharsFor(name)
        val valid = when {
            name == LiveVoiceProtocol.DTMF_FUNCTION && config.enablePhoneDtmf -> LiveVoiceProtocol.validDtmfArguments(args)
            name in LiveVoiceProtocol.phoneDeskToolNames && config.enablePhoneDtmf -> LiveVoiceProtocol.validDeskArguments(name, args)
            name in LiveVoiceProtocol.deskToolNames && config.agentTools -> LiveVoiceProtocol.validDeskArguments(name, args)
            else -> return "unsupported_tool"
        }
        return if (fits && valid) null else "invalid_arguments"
    }

    fun answer(id: String, result: JsonObject): Boolean {
        val call = open.firstNotNullOfOrNull { batch -> batch.firstOrNull { it.id == id } } ?: return false
        if (call.result != null) return false
        call.result = result
        return true
    }

    /** The batches whose results are all there. They are handed out once. */
    fun ready(): List<Batch> {
        val done = open.filter { batch -> batch.all { it.result != null } }
        open.removeAll(done.toSet())
        return done.map { batch ->
            val (wanted, late) = batch.partition { it.wanted }
            fun List<Call>.answers() = map { GeminiLiveProtocol.ToolAnswer(it.id, it.name, it.result!!) }
            Batch(wanted.answers(), late.answers())
        }
    }

    /** The service took a call back. The work may have begun already, so its result is kept. */
    fun withdraw(id: String) {
        open.forEach { batch -> batch.filter { it.id == id }.forEach { it.wanted = false } }
    }

    /** A new connection knows none of the calls of the old one. */
    fun orphan() = open.forEach { batch -> batch.forEach { it.wanted = false } }
}
