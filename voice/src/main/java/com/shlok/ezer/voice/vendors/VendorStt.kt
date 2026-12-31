package com.shlok.ezer.voice.vendors

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.engine.model.Pcm16
import com.shlok.ezer.voice.Wav
import com.shlok.ezer.voice.vendors.VendorHttp.long
import com.shlok.ezer.voice.vendors.VendorHttp.path
import com.shlok.ezer.voice.vendors.VendorHttp.string
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64

/**
 * Upload-style recognition for vendors with their own APIs: one finished utterance (16 kHz mono PCM, wrapped as
 * WAV) in, its text out. [language] is a BCP-47 tag or null for automatic.
 */
internal fun interface UtteranceRecognizer {
    suspend fun recognize(wav: ByteArray, language: String?): String
}

internal object VendorStt {
    private val WAV = "audio/wav".toMediaType()
    private val JSON = "application/json; charset=utf-8".toMediaType()

    /** ISO 639-1 part of a BCP-47 tag ("en-US" → "en"). */
    fun iso(language: String?): String? = language?.substringBefore('-')?.lowercase()?.takeIf { it.length in 2..3 }

    fun elevenLabs(apiKey: String, model: String) = UtteranceRecognizer { wav, language ->
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model_id", model)
            .addFormDataPart("file", "audio.wav", wav.toRequestBody(WAV))
            .apply { iso(language)?.let { addFormDataPart("language_code", it) } }
            .build()
        val request = Request.Builder().url("https://api.elevenlabs.io/v1/speech-to-text")
            .header("xi-api-key", apiKey).post(body).build()
        VendorHttp.jsonObject(request).path("text").string().orEmpty().trim()
    }

    fun deepgramUrl(model: String, language: String?): String {
        val lang = iso(language)
        return "https://api.deepgram.com/v1/listen?model=$model&smart_format=true" +
            if (lang != null) "&language=$lang" else "&detect_language=true"
    }

    fun deepgram(apiKey: String, model: String) = UtteranceRecognizer { wav, language ->
        val request = Request.Builder().url(deepgramUrl(model, language))
            .header("Authorization", "Token $apiKey").post(wav.toRequestBody(WAV)).build()
        parseDeepgram(VendorHttp.jsonObject(request))
    }

    fun parseDeepgram(root: JsonObject): String =
        root.path("results", "channels", 0, "alternatives", 0, "transcript").string().orEmpty().trim()

    /** Azure needs a full locale; a bare or missing tag falls back to US English. */
    fun azureLocale(language: String?): String = when {
        language == null -> "en-US"
        language.contains('-') -> language
        language == "en" -> "en-US"
        language == "zh" -> "zh-CN"
        else -> "$language-${language.uppercase()}"
    }

    fun azure(apiKey: String, region: String) = UtteranceRecognizer { wav, language ->
        val url = "https://$region.stt.speech.microsoft.com/speech/recognition/conversation/cognitiveservices/v1" +
            "?language=${azureLocale(language)}&format=simple"
        val request = Request.Builder().url(url)
            .header("Ocp-Apim-Subscription-Key", apiKey)
            .post(wav.toRequestBody("audio/wav; codecs=audio/pcm; samplerate=${Wav.RATE}".toMediaType())).build()
        parseAzure(VendorHttp.jsonObject(request))
    }

    fun parseAzure(root: JsonObject): String = when (root.path("RecognitionStatus").string()) {
        "Success" -> root.path("DisplayText").string().orEmpty().trim()
        "NoMatch", "InitialSilenceTimeout", "BabbleTimeout" -> ""
        else -> throw ModelError.BadResponse("recognition failed: ${root.path("RecognitionStatus").string()}")
    }

    // ---- Alibaba Cloud DashScope: Qwen ASR whole-clip recognition over multimodal-generation ----

    private const val MULTIMODAL_PATH = "/api/v1/services/aigc/multimodal-generation/generation"

    /** A bare host (`https://dashscope-intl.aliyuncs.com`) or `.../api/v1` gets the generation path appended. */
    fun qwenAsrUrl(endpoint: String): String {
        val base = endpoint.trim().trimEnd('/')
        return if ("/services/" in base) base else base.removeSuffix("/api/v1") + MULTIMODAL_PATH
    }

    /**
     * `qwen3-asr-*` takes `{"audio": dataUri}` with `parameters.asr_options.language`; the Qwen-Audio-ASR family
     * (`qwen-audio-*-asr-*`) takes `{"type":"input_audio","input_audio":{"data": dataUri}}` with
     * `parameters.format` / `sample_rate` / `language_hints`.
     */
    fun qwenAsrBody(model: String, wav: ByteArray, language: String?): String = buildJsonObject {
        val audio = "data:audio/wav;base64," + Base64.getEncoder().encodeToString(wav)
        val lang = iso(language)
        val legacy = model.startsWith("qwen3-asr")
        put("model", model)
        putJsonObject("input") {
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject {
                            if (legacy) put("audio", audio) else {
                                put("type", "input_audio")
                                putJsonObject("input_audio") { put("data", audio) }
                            }
                        }
                    }
                }
            }
        }
        putJsonObject("parameters") {
            if (legacy) {
                putJsonObject("asr_options") {
                    put("enable_itn", false)
                    lang?.let { put("language", it) }
                }
            } else {
                put("format", "wav")
                put("sample_rate", (Pcm16.parseWav(wav)?.sampleRate ?: Wav.RATE).toString())
                lang?.let { putJsonArray("language_hints") { add(JsonPrimitive(it)) } }
            }
        }
    }.toString()

    fun qwenAsr(endpoint: String, model: String, apiKey: String) = UtteranceRecognizer { wav, language ->
        val request = Request.Builder().url(qwenAsrUrl(endpoint)).header("Authorization", "Bearer $apiKey")
            .header("X-DashScope-SSE", "disable")
            .post(qwenAsrBody(model, wav, language).toRequestBody(JSON)).build()
        parseQwenAsr(VendorHttp.jsonObject(request))
    }

    /** Qwen-Audio-ASR answers `output.text`; qwen3-asr answers `output.choices[0].message.content[0].text`. */
    fun parseQwenAsr(root: JsonObject): String {
        root.path("code").string()?.takeIf { it.isNotEmpty() }?.let { code ->
            throw if (code.contains("Auth", true) || code.contains("ApiKey", true)) ModelError.Auth()
            else ModelError.Server(400, "$code ${root.path("message").string().orEmpty()}".trim())
        }
        val text = root.path("output", "text").string()
            ?: root.path("output", "choices", 0, "message", "content", 0, "text").string()
            ?: throw ModelError.BadResponse("no transcript in response")
        return text.trim()
    }
}
