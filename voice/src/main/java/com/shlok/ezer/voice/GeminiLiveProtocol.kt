package com.shlok.ezer.voice

import com.shlok.ezer.core.engine.frontdesk.DeskToolSet
import com.shlok.ezer.core.engine.frontdesk.DeskTools
import com.shlok.ezer.voice.LiveVoiceProtocol.string
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Messages of Google's Live API: one WebSocket, JSON frames, 16 kHz PCM in and 24 kHz PCM out. */
object GeminiLiveProtocol {
    const val ENDPOINT = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    const val MODEL = "gemini-4-live"
    const val VOICE = "Kore"
    const val KEY_HEADER = "x-goog-api-key"

    fun url(endpoint: String): HttpUrl {
        val base = endpoint.trim().ifEmpty { ENDPOINT }
        require(base.startsWith("wss://")) { "Invalid realtime voice endpoint" }
        return ("https://" + base.removePrefix("wss://")).toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid realtime voice endpoint")
    }

    /** Reads the model's entry. The Live API drops a connection with a wrong key without saying why; this address says it. */
    fun keyCheckUrl(endpoint: String, model: String): HttpUrl =
        url(endpoint).newBuilder().encodedPath("/v1beta/models/").addPathSegment(model.removePrefix("models/")).query(null).build()

    /** [handle]: an earlier connection of the same conversation to go on with. */
    fun setup(config: LiveVoiceConfig, handle: String?): String = message("setup") {
        put("model", "models/" + config.model.removePrefix("models/"))
        putJsonObject("generationConfig") {
            put("responseModalities", JsonArray(listOf(JsonPrimitive("AUDIO"))))
            // The 2.5 models drop the call with an internal error when they think before they use a tool.
            if ("gemini-2.5-" in config.model) putJsonObject("thinkingConfig") { put("thinkingBudget", 0) }
            putJsonObject("speechConfig") {
                putJsonObject("voiceConfig") { putJsonObject("prebuiltVoiceConfig") { put("voiceName", config.speaker) } }
            }
        }
        val instructions = OpenAiCallProtocol.instructions(config)
        if (instructions.isNotBlank()) put("systemInstruction", content(null, instructions))
        put("inputAudioTranscription", EMPTY)
        put("outputAudioTranscription", EMPTY)
        // Without these a conversation ends after a quarter of an hour, and with its first connection.
        putJsonObject("contextWindowCompression") { put("slidingWindow", EMPTY) }
        putJsonObject("sessionResumption") { handle?.let { put("handle", it) } }
        val tools = tools(config)
        if (tools.isNotEmpty()) put("tools", JsonArray(listOf(buildJsonObject { put("functionDeclarations", JsonArray(tools)) })))
    }

    private fun tools(config: LiveVoiceConfig): List<JsonObject> = buildList {
        if (config.enablePhoneDtmf) addAll(LiveVoiceProtocol.phoneCallTools(config.languageTag).filterIsInstance<JsonObject>())
        if (config.agentTools) addAll(DeskTools.specs(DeskToolSet.User))
    }.map { spec ->
        buildJsonObject {
            put("name", spec.getValue("name"))
            spec["description"]?.let { put("description", it) }
            spec["parameters"]?.let { put("parametersJsonSchema", it) }
        }
    }

    fun audio(bytes: ByteArray, count: Int): String = message("realtimeInput") {
        putJsonObject("audio") {
            put("mimeType", "audio/pcm;rate=${LiveVoiceProtocol.INPUT_RATE}")
            put("data", Base64.getEncoder().encodeToString(if (bytes.size == count) bytes else bytes.copyOf(count)))
        }
    }

    /** The microphone pauses. What was said so far counts as said. */
    val AUDIO_PAUSED: String = message("realtimeInput") { put("audioStreamEnd", true) }

    /** Something the model answers at once. */
    fun say(text: String): String = message("realtimeInput") { put("text", text) }

    /** Something the model only has to know. */
    fun note(text: String): String = message("clientContent") {
        put("turns", JsonArray(listOf(content("user", text))))
        put("turnComplete", false)
    }

    fun greeting(text: String): String = say("Say exactly this aloud, word for word, and nothing else. It is not a request, so call no tool: $text")

    class ToolAnswer(val id: String, val name: String, val result: JsonObject)

    fun toolResults(answers: List<ToolAnswer>): String = message("toolResponse") {
        put("functionResponses", JsonArray(answers.map { answer ->
            buildJsonObject { put("id", answer.id); put("name", answer.name); put("response", answer.result) }
        }))
    }

    fun parse(text: String): JsonObject? {
        if (text.length > LiveVoiceProtocol.OPENAI_MAX_FRAME_CHARS) return null
        return try { Json.parseToJsonElement(text) as? JsonObject } catch (_: IllegalArgumentException) { null }
    }

    /** The sound in one answer frame, in order. Thoughts come as text parts and are left out. */
    fun sound(modelTurn: JsonObject): List<ByteArray>? {
        val parts = (modelTurn["parts"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        return parts.mapNotNull { (it["inlineData"] as? JsonObject)?.string("data") }.map { data ->
            val pcm = try { Base64.getDecoder().decode(data) } catch (_: IllegalArgumentException) { return null }
            if (pcm.size > LiveVoiceProtocol.OPENAI_MAX_OUTPUT_BYTES) return null
            if (pcm.size % 2 == 0) pcm else pcm.copyOf(pcm.size - 1)
        }
    }

    /** What a closed connection means. The reason is only looked at, never kept or shown. */
    fun closeKind(code: Int, reason: String): LiveVoiceException.Kind {
        val words = reason.lowercase()
        return when {
            "api key" in words || "permission" in words || "unauthenticated" in words -> LiveVoiceException.Kind.AUTH
            "quota" in words || "rate limit" in words || "resource_exhausted" in words || "resource exhausted" in words ->
                LiveVoiceException.Kind.RATE_LIMITED
            code == INVALID_DATA || code == POLICY -> LiveVoiceException.Kind.PROVIDER
            else -> LiveVoiceException.Kind.NETWORK
        }
    }

    /** "9.5s" as milliseconds. */
    fun millis(duration: String?): Long? = duration?.trim()?.removeSuffix("s")?.toDoubleOrNull()?.let { (it * 1_000).toLong() }

    private val EMPTY = JsonObject(emptyMap())
    private const val INVALID_DATA = 1007
    private const val POLICY = 1008

    private fun content(role: String?, text: String) = buildJsonObject {
        role?.let { put("role", it) }
        put("parts", JsonArray(listOf(buildJsonObject { put("text", text) })))
    }

    private fun message(kind: String, body: JsonObjectBuilder.() -> Unit): String = buildJsonObject { putJsonObject(kind, body) }.toString()
}
