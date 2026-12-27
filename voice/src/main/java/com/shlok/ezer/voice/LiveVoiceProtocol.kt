package com.shlok.ezer.voice

import com.shlok.ezer.core.engine.frontdesk.DeskPersona
import com.shlok.ezer.core.engine.frontdesk.DeskToolSet
import com.shlok.ezer.core.engine.frontdesk.DeskTools
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

data class LiveVoiceConfig(
    val systemPrompt: String = "",
    val speaker: String = OpenAiCallProtocol.VOICE,
    val model: String = OpenAiCallProtocol.MODEL,
    /** Tools are enabled only for an owned carrier call, never a briefing or connection test. */
    val enablePhoneDtmf: Boolean = false,
    
    val agentTools: Boolean = false,
    val deskPersona: DeskPersona = DeskPersona(),
    
    val languageTag: String? = null,
) {
    init {
        require(systemPrompt.length <= MAX_PROMPT_CHARS) { "Realtime system prompt is too long" }
        require(speaker.isNotBlank() && speaker.length <= 128) { "Invalid realtime speaker" }
        require(model.isNotBlank() && model.length <= 128 && model.all { it.code in 33..126 }) { "Invalid realtime model" }
    }

    companion object {
        private const val MAX_PROMPT_CHARS = 24_576
    }
}

/** The realtime dialogue API uses JSON WebSocket text frames with Base64 PCM. */
object LiveVoiceProtocol {
    const val INPUT_RATE = 16_000
    const val OUTPUT_RATE = 24_000
    const val CHUNK_BYTES = 640 // 20 ms of 16 kHz mono s16le.
    const val MAX_INPUT_BYTES = 5 * CHUNK_BYTES
    const val MAX_OUTPUT_BYTES = OUTPUT_RATE * 2 // At most one second in one packet.
    // Self-hosted OpenAI-compatible servers (LocalAI) send a whole reply in one delta and repeat it in response.done.
    const val OPENAI_MAX_FRAME_CHARS = 16 * 1024 * 1024
    const val OPENAI_MAX_OUTPUT_BYTES = OUTPUT_RATE * 2 * 300
    // OpenAI-protocol servers generate audio faster than real time (LocalAI: whole reply at once), so a reply piles up ahead of playback.
    const val OPENAI_MAX_PENDING_BYTES = OPENAI_MAX_OUTPUT_BYTES

    const val SESSION_CREATED = "session.created"
    const val SESSION_UPDATED = "session.updated"
    const val DTMF_FUNCTION = "send_dtmf"
    const val MAX_DTMF_DIGITS = 32
    const val MAX_UTTERANCE_CHARS = 4_096

    const val MAX_FUNCTION_CALLS = 128
    const val MAX_FUNCTION_BATCH = 8
    const val MAX_FUNCTION_ARGUMENT_CHARS = 256
    const val MAX_TOOL_RESULT_CHARS = 2048
    const val INPUT_AUDIO_COMMITTED = "input_audio_buffer.committed"
    const val USER_STARTED = "conversation.item.input_audio_transcription.started"
    const val USER_COMPLETED = "conversation.item.input_audio_transcription.completed"
    const val USER_FAILED = "conversation.item.input_audio_transcription.failed"
    const val TEXT_DELTA = "response.output_text.delta"
    const val TEXT_DONE = "response.output_text.done"
    const val AUDIO_STARTED = "response.output_audio.started"
    const val AUDIO_DELTA = "response.output_audio.delta"
    const val AUDIO_DONE = "response.output_audio.done"
    const val CANCELED = "response.canceled"
    const val ERROR = "error"

    fun audio(eventId: String, bytes: ByteArray, count: Int): String = message("input_audio_buffer.append", eventId) {
        put("audio", Base64.getEncoder().encodeToString(if (bytes.size == count) bytes else bytes.copyOf(count)))
    }

    fun phoneTools(languageTag: String? = null): JsonArray {
        return JsonArray(listOf(buildJsonObject {
            put("type", "function")
            put("name", DTMF_FUNCTION)
            put("description", "Send real telephone DTMF keypad tones when an automated phone menu explicitly asks for keypad input; speaking digits aloud cannot replace keypad tones. Only choose options matching the current task and heard menu, never guess passwords or verification codes, and wait for the tool result without claiming success on failure.")
            putJsonObject("parameters") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("digits") {
                        put("type", "string")
                        put("pattern", "^[0-9*#]{1,32}$")
                        put("minLength", 1)
                        put("maxLength", MAX_DTMF_DIGITS)
                        put("description", "Sequential telephone keypad digits to send; only 0-9, *, and # are allowed, up to 32 characters.")
                    }
                }
                put("required", JsonArray(listOf(JsonPrimitive("digits"))))
                put("additionalProperties", false)
            }
        }))
    }

    
    fun phoneCallTools(languageTag: String? = null) = JsonArray(phoneTools(languageTag) + DeskTools.specs(DeskToolSet.Phone))

    fun validCallId(id: String): Boolean = id.length in 1..128 && id.all { it in '!'..'~' }

    fun validDtmfArguments(arguments: JsonObject): Boolean {
        val digits = arguments.string("digits") ?: return false
        return arguments.keys == setOf("digits") && digits.length in 1..MAX_DTMF_DIGITS &&
            digits.all { it in '0'..'9' || it == '*' || it == '#' }
    }

    
    val deskToolNames: Set<String> = DeskTools.specs(DeskToolSet.User).map { it.string("name")!! }.toSet()

    
    val phoneDeskToolNames: Set<String> = DeskTools.specs(DeskToolSet.Phone).map { it.string("name")!! }.toSet()

    
    fun validDeskArguments(name: String, arguments: JsonObject): Boolean {
        val parameters = (DeskTools.specs(DeskToolSet.User) + DeskTools.specs(DeskToolSet.Phone)).firstOrNull { it.string("name") == name }
            ?.get("parameters") as? JsonObject ?: return false
        val properties = (parameters["properties"] as? JsonObject)?.keys ?: return false
        val required = (parameters["required"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        return properties.containsAll(arguments.keys) && arguments.values.all { it is JsonPrimitive && it.isString } &&
            required.all { !arguments.string(it).isNullOrBlank() }
    }

    /**
     * Argument envelopes are tool-sized: a DTMF batch is tiny; tools carrying the user's words get a full utterance
     * plus the other fields (title, note, result_of), all possibly sent as `\uXXXX` escapes. The words alone are checked
     * against [MAX_UTTERANCE_CHARS] after parsing, so a near-limit utterance is never lost to the envelope.
     */
    fun maxArgumentCharsFor(name: String?): Int = when (name) {
        DeskTools.DISPATCH, DeskTools.ADD, DeskTools.ANSWER, DeskTools.CANCEL, DeskTools.ASK_OWNER -> MAX_WORDS_ARGUMENT_CHARS
        else -> MAX_FUNCTION_ARGUMENT_CHARS
    }

    /** One escaped character takes at most six (`\uXXXX`); the rest covers keys, quotes and separators. */
    private const val MAX_WORDS_ARGUMENT_CHARS = (MAX_UTTERANCE_CHARS + 3 * MAX_FUNCTION_ARGUMENT_CHARS) * 6 + MAX_FUNCTION_ARGUMENT_CHARS

    private fun message(
        type: String,
        eventId: String,
        payload: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {},
    ): String = buildJsonObject {
        put("type", type)
        put("event_id", eventId)
        payload()
    }.toString()

    fun parse(text: String, maxChars: Int = OPENAI_MAX_FRAME_CHARS): JsonObject? {
        if (text.length > maxChars) return null
        return try {
            (Json.parseToJsonElement(text) as? JsonObject)?.takeIf { !it.string("type").isNullOrBlank() }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun pcm(frame: JsonObject, maxBytes: Int = MAX_OUTPUT_BYTES): ByteArray? {
        val base64 = frame.string("delta") ?: return null
        if (base64.length > (maxBytes + 2) / 3 * 4) return null
        return try {
            Base64.getDecoder().decode(base64).takeIf { it.size <= maxBytes && it.size % 2 == 0 }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    fun errorCode(frame: JsonObject): Long? {
        val error = frame["error"] as? JsonObject
        return (error?.get("code") as? JsonPrimitive)?.content?.toLongOrNull()
            ?: (error?.get("status_code") as? JsonPrimitive)?.content?.toLongOrNull()
            ?: (frame["code"] as? JsonPrimitive)?.content?.toLongOrNull()
    }
}
