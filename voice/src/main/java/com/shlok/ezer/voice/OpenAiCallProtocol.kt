package com.shlok.ezer.voice

import com.shlok.ezer.core.engine.assembly.DeskToolIndex
import com.shlok.ezer.core.engine.frontdesk.DeskPrompt
import com.shlok.ezer.core.engine.frontdesk.DeskToolSet
import com.shlok.ezer.core.engine.frontdesk.DeskTools
import com.shlok.ezer.voice.LiveVoiceProtocol.string
import com.shlok.ezer.voice.model.RetiredVoiceModels
import com.shlok.ezer.voice.model.VoiceCapability
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** OpenAI GA Realtime WebSocket messages. The phone audio bridge supplies 16 kHz PCM. */
object OpenAiCallProtocol {
    const val ENDPOINT = "wss://api.openai.com/v1/realtime"
    const val MODEL = "gpt-realtime-2.1"
    
    const val TRANSCRIBE_MODEL = "gpt-transcribe"
    const val VOICE = "marin"

    
    const val SPEECH_MODEL = "gpt-realtime-2.1-mini"
    const val SPEECH_RATE = 24000

    
    val SPEECH_VOICES = listOf("marin", "cedar", "alloy", "ash", "ballad", "coral", "echo", "sage", "shimmer", "verse")

    
    fun speechVoice(voice: String): String = voice.trim().let { if (it.isEmpty() || it in SPEECH_ONLY_VOICES) VOICE else it }

    private val SPEECH_ONLY_VOICES = setOf("fable", "nova", "onyx")

    private const val READ_ALOUD = "You are a text-to-speech voice. Read the given text aloud exactly as written, word for word, " +
        "in the language it is written in. Do not answer it, comment on it, translate it or add anything."

    
    fun speechSession(voice: String, speed: Float) = buildJsonObject {
        put("type", "session.update")
        putJsonObject("session") {
            put("type", "realtime")
            put("instructions", READ_ALOUD)
            put("output_modalities", JsonArray(listOf(JsonPrimitive("audio"))))
            putJsonObject("audio") {
                putJsonObject("output") {
                    putJsonObject("format") { put("type", "audio/pcm"); put("rate", SPEECH_RATE) }
                    put("voice", voice)
                    put("speed", speed.coerceIn(0.25f, 1.5f))
                }
            }
        }
    }.toString()

    
    fun readAloud(text: String) = buildJsonObject {
        put("type", "response.create")
        putJsonObject("response") {
            put("conversation", "none")
            put("input", JsonArray(emptyList()))
            put("output_modalities", JsonArray(listOf(JsonPrimitive("audio"))))
            put("instructions", "$READ_ALOUD\n\nSay exactly the following text:\n\n$text")
        }
    }.toString()

    /** Compatible servers (e.g. LocalAI) would try to load OpenAI's STT name; let them keep their own. */
    fun transcriptionModel(url: okhttp3.HttpUrl): String? = RealtimeDialect.of(url.host).transcriptionModel

    
    fun url(endpoint: String, model: String): okhttp3.HttpUrl {
        val base = endpoint.trim().ifEmpty { ENDPOINT }
        require(base.startsWith("wss://")) { "Invalid realtime voice endpoint" }
        val parsed = (("https://" + base.removePrefix("wss://")).toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid realtime voice endpoint"))
        val dialect = RealtimeDialect.of(parsed.host)
        if (!dialect.modelInUrl) return dialect.address(parsed)
        return if (parsed.queryParameter("model") != null) parsed
        else parsed.newBuilder()
            .addQueryParameter("model", RetiredVoiceModels.current(parsed.host, VoiceCapability.REALTIME, model)).build()
    }

    fun configure(config: LiveVoiceConfig, transcriptionModel: String? = TRANSCRIBE_MODEL, dialect: RealtimeDialect = RealtimeDialect.OpenAi) = buildJsonObject {
        put("type", "session.update")
        putJsonObject("session") {
            put("type", "realtime")
            put("instructions", instructions(config))
            if (!dialect.modelInUrl) put("model", config.model)
            val turns = buildJsonObject { put("type", "server_vad") }
            if (dialect.flatVoice) { put("voice", config.speaker); put("turn_detection", turns) }
            val format = buildJsonObject { put("type", "audio/pcm"); put("rate", 24000) }
            putJsonObject("audio") {
                putJsonObject("input") {
                    put("format", format)
                    putJsonObject("transcription") { transcriptionModel?.let { put("model", it) } }
                    if (!dialect.flatVoice) put("turn_detection", turns)
                }
                putJsonObject("output") { put("format", format); if (!dialect.flatVoice) put("voice", config.speaker) }
            }
            val tools = buildList<JsonElement> {
                if (config.enablePhoneDtmf) addAll(LiveVoiceProtocol.phoneCallTools(config.languageTag))
                if (config.agentTools) addAll(DeskTools.specs(DeskToolSet.User))
            }
            if (tools.isNotEmpty()) put("tools", JsonArray(tools))
        }
    }.toString()

    /** In-app call makes the model the front desk, so the spoken desk prompt leads the instructions. */
    internal fun instructions(config: LiveVoiceConfig): String = if (config.agentTools) {
        listOf(DeskPrompt.user(spoken = true, persona = config.deskPersona, toolIndex = DeskToolIndex.text), config.systemPrompt)
            .filter { it.isNotBlank() }.joinToString("\n\n")
    } else config.systemPrompt

    fun errorKind(error: JsonObject?): LiveVoiceException.Kind = when (error?.string("code")) {
        "invalid_api_key", "insufficient_permissions" -> LiveVoiceException.Kind.AUTH
        "rate_limit_exceeded", "insufficient_quota" -> LiveVoiceException.Kind.RATE_LIMITED
        else -> LiveVoiceException.Kind.PROVIDER
    }

    fun truncate(itemId: String, index: Int, playedMs: Int) = buildJsonObject {
        put("type", "conversation.item.truncate")
        put("item_id", itemId)
        put("content_index", index)
        put("audio_end_ms", playedMs)
    }.toString()

    fun greeting(text: String, noticeId: String? = null) = buildJsonObject {
        put("type", "response.create")
        putJsonObject("response") {
            put("instructions", "Speak this greeting verbatim: " + text)
            put("tool_choice", "none")
            noticeId?.let { putJsonObject("metadata") { put("ezer_notice_id", it) } }
        }
    }.toString()

    
    fun systemNote(text: String) = buildJsonObject {
        put("type", "conversation.item.create")
        putJsonObject("item") {
            put("type", "message")
            put("role", "system")
            put("content", JsonArray(listOf(buildJsonObject {
                put("type", "input_text")
                put("text", text)
            })))
        }
    }.toString()

    
    fun respond(noticeId: String? = null) = buildJsonObject {
        put("type", "response.create")
        noticeId?.let { id -> putJsonObject("response") { putJsonObject("metadata") { put("ezer_notice_id", id) } } }
    }.toString()

    fun toolResult(id: String, result: JsonObject) = buildJsonObject {
        put("type", "conversation.item.create")
        putJsonObject("item") {
            put("type", "function_call_output")
            put("call_id", id)
            put("output", result.toString())
        }
    }.toString()
}
