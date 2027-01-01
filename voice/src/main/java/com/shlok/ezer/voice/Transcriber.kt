package com.shlok.ezer.voice

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.engine.model.ServiceCalls
import com.shlok.ezer.core.voice.NothingSaid
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.voice.model.RetiredVoiceModels
import com.shlok.ezer.voice.model.VoiceCapability
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64

class Transcriber(
    private val http: OkHttpClient,
    private val headers: Map<String, String> = emptyMap(),
) {
    suspend fun transcribe(
        p: Provider, key: String?, model: String, method: TranscribeMethod, wav: ByteArray, language: String?,
        mime: String = "audio/wav", filename: String = "audio.wav", live: Boolean = false,
    ): String {
        val base = p.baseUrl.trim().trimEnd('/')
        val gemini = p.kind == ProviderConfig.Kind.Gemini
        val format = formatOf(mime)
        val request = when (method) {
            TranscribeMethod.AudioTranscriptions -> {
                val sent = RetiredVoiceModels.current(RetiredVoiceModels.hostOf(base), VoiceCapability.STT, model)
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("file", filename, wav.toRequestBody(mime.toMediaType()))
                    .addFormDataPart("model", sent)
                    .apply { if (!language.isNullOrBlank()) addFormDataPart(languageField(sent), language) }
                    // Then it says for each part how sure it is that somebody spoke. Only asked where it is known to work.
                    .apply { if (live && doubts(base, sent)) addFormDataPart("response_format", "verbose_json") }
                    .build()
                builder("$base/audio/transcriptions", key, gemini).post(body).build()
            }
            TranscribeMethod.ChatInputAudio, TranscribeMethod.ChatInputAudioUri, TranscribeMethod.ChatInputAudioOnly -> {
                val data = if (method == TranscribeMethod.ChatInputAudio) base64(wav) else "data:$mime;base64,${base64(wav)}"
                val payload = buildJsonObject {
                    put("model", model)
                    put("stream", false)
                    put("messages", buildJsonArray {
                        add(buildJsonObject {
                            put("role", "user")
                            put("content", buildJsonArray {
                                add(buildJsonObject {
                                    put("type", "input_audio")
                                    putJsonObject("input_audio") { put("data", data); put("format", format) }
                                })
                                if (method != TranscribeMethod.ChatInputAudioOnly) {
                                    add(buildJsonObject { put("type", "text"); put("text", INSTRUCTION) })
                                }
                            })
                        })
                    })
                }
                builder("$base/chat/completions", key, gemini).post(payload.toString().toRequestBody(JSON)).build()
            }
            TranscribeMethod.GeminiInline -> {
                val payload = buildJsonObject {
                    put("contents", buildJsonArray {
                        add(buildJsonObject {
                            put("parts", buildJsonArray {
                                add(buildJsonObject {
                                    putJsonObject("inline_data") { put("mime_type", mime); put("data", base64(wav)) }
                                })
                                add(buildJsonObject { put("text", INSTRUCTION) })
                            })
                        })
                    })
                }
                builder("${base.removeSuffix("/v1beta")}/v1beta/models/$model:generateContent", key, gemini).post(payload.toString().toRequestBody(JSON)).build()
            }
        }
        return parse(method, ServiceCalls.json(http, request, model, TIMEOUT_SEC, listOfNotNull(key?.takeIf { it.isNotEmpty() })))
    }

    private fun builder(url: String, key: String?, gemini: Boolean): Request.Builder = Request.Builder().url(url).apply {
        headers.forEach { (k, v) -> ServiceCalls.header(this, k, v) }
        if (!key.isNullOrEmpty()) {
            if (gemini) ServiceCalls.header(this, "x-goog-api-key", key) else ServiceCalls.header(this, "Authorization", "Bearer $key")
        }
    }

    private fun parse(method: TranscribeMethod, root: JsonObject): String {
        val text = when (method) {
            TranscribeMethod.AudioTranscriptions -> said(root) ?: root.str("text")
            TranscribeMethod.ChatInputAudio, TranscribeMethod.ChatInputAudioUri, TranscribeMethod.ChatInputAudioOnly -> {
                val msg = ((root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
                when (val c = msg?.get("content")) {
                    is JsonPrimitive -> c.contentOrNull
                    is JsonArray -> c.mapNotNull { (it as? JsonObject)?.str("text") }.joinToString("")
                    else -> null
                }
            }
            TranscribeMethod.GeminiInline -> {
                val cand = (root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
                val parts = (cand?.get("content") as? JsonObject)?.get("parts") as? JsonArray
                if (cand == null) null else parts.orEmpty().mapNotNull { (it as? JsonObject)?.str("text") }.joinToString("")
            }
        }
        return (text ?: throw ModelError.BadResponse("no text field")).trim()
    }

    /** The parts in which somebody spoke, or null when the answer does not tell. */
    private fun said(root: JsonObject): String? {
        val parts = (root["segments"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.ifEmpty { null } ?: return null
        val spoken = parts.filterNot { part ->
            val silence = part.num("no_speech_prob") ?: return@filterNot false
            silence > NO_SPEECH && ((part.num("avg_logprob") ?: 0.0) < UNSURE || NothingSaid.unsure(part.str("text").orEmpty()))
        }
        return if (spoken.size == parts.size) null else spoken.joinToString("") { it.str("text").orEmpty() }
    }

    private fun JsonObject.num(k: String): Double? = (this[k] as? JsonPrimitive)?.doubleOrNull

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun base64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)

    
    private fun formatOf(mime: String): String = when (mime.substringAfter('/', "").substringBefore(';').lowercase()) {
        "mpeg", "mp3" -> "mp3"
        "mp4", "m4a", "x-m4a" -> "m4a"
        "webm" -> "webm"
        "ogg", "opus" -> "ogg"
        else -> "wav"
    }

    companion object {
        /** Long recordings take a while. */
        private const val TIMEOUT_SEC = 300
        /** The limits Whisper itself uses to skip a silent part. */
        private const val NO_SPEECH = 0.6
        private const val UNSURE = -1.0

        internal fun doubts(base: String, model: String): Boolean =
            model.startsWith("whisper") && RetiredVoiceModels.hostOf(base) in setOf("api.groq.com", "api.openai.com")

        private val JSON = "application/json".toMediaType()

        
        internal fun languageField(model: String): String =
            if (model.startsWith("gpt-transcribe")) "languages[]" else "language"

        
        private const val INSTRUCTION = "Transcribe this recording word for word. Output only the transcript text."

        
        fun supports(p: Provider): Boolean = when (p.kind) {
            ProviderConfig.Kind.OpenAiCompat, ProviderConfig.Kind.OpenAiResponses, ProviderConfig.Kind.Gemini -> p.signIn == null
            else -> false
        }
    }
}
