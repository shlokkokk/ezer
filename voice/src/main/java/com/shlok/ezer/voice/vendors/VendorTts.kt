package com.shlok.ezer.voice.vendors

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsError
import com.shlok.ezer.core.model.TtsModel
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.model.TtsResponse
import com.shlok.ezer.core.engine.model.Pcm16
import com.shlok.ezer.voice.vendors.VendorHttp.long
import com.shlok.ezer.voice.vendors.VendorHttp.path
import com.shlok.ezer.voice.vendors.VendorHttp.string
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.UUID

/** Raw synthesized speech: 16-bit mono PCM at [sampleRate]. */
internal class PcmAudio(val pcm: ByteArray, val sampleRate: Int)

/** One vendor call: a piece of text (within the vendor's length limit) to PCM. */
internal fun interface PieceSynthesizer {
    suspend fun synthesize(text: String, voice: String, speed: Float): PcmAudio
}

/**
 * A [TtsModel] over a vendor's own API. Long text is cut at sentence marks into pieces the vendor accepts, each piece
 * is synthesized in turn and the PCM joined into one WAV.
 */
internal class VendorTtsModel(
    override val name: String,
    override val capabilities: TtsCapabilities,
    private val defaultVoice: String,
    private val pieceChars: Int,
    private val piece: PieceSynthesizer,
) : TtsModel {
    override suspend fun synthesize(request: TtsRequest): TtsResponse {
        val text = request.text.trim()
        if (text.isEmpty()) throw TtsError.Unsupported("text is empty")
        val voice = request.voice?.takeIf { it.isNotBlank() } ?: defaultVoice
        val speed = (request.speed ?: 1f).coerceIn(0.5f, 2f)
        val out = ByteArrayOutputStream()
        var rate = 0
        for (part in VendorTts.pieces(text, pieceChars)) {
            val audio = piece.synthesize(part, voice, speed)
            if (rate == 0) rate = audio.sampleRate
            val pcm = if (audio.sampleRate == rate) audio.pcm
            else Pcm16.toBytes(Pcm16.resample(Pcm16.toSamples(audio.pcm), audio.sampleRate, rate))
            out.write(pcm)
        }
        if (out.size() == 0) throw TtsError.BadAudio("no audio returned")
        return TtsResponse(Pcm16.wav(out.toByteArray(), rate), "audio/wav", rate)
    }
}

internal object VendorTts {
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private const val BREAKS = "\u3002\uff01\uff1f\uff1b!?;\n\uff0c,\u3001\uff1a:"

    /** Splits [text] into pieces of at most [limit] chars, preferring sentence and then clause marks. */
    fun pieces(text: String, limit: Int): List<String> {
        if (text.length <= limit) return listOf(text)
        val out = mutableListOf<String>()
        var rest = text
        while (rest.length > limit) {
            val window = rest.substring(0, limit)
            val cut = window.indexOfLast { it in "\u3002\uff01\uff1f\uff1b!?;\n" }.takeIf { it >= limit / 3 }
                ?: window.indexOfLast { it in BREAKS || it == ' ' }.takeIf { it >= limit / 3 }
                ?: (limit - 1)
            out += rest.substring(0, cut + 1).trim()
            rest = rest.substring(cut + 1)
        }
        if (rest.isNotBlank()) out += rest.trim()
        return out.filter { it.isNotEmpty() }
    }

    /** A WAV or headerless PCM body, normalized to [PcmAudio]. */
    fun pcmOf(bytes: ByteArray, assumedRate: Int): PcmAudio =
        Pcm16.parseWav(bytes)?.let { PcmAudio(Pcm16.toBytes(it.samples), it.sampleRate) } ?: PcmAudio(bytes, assumedRate)

    // ---- Bailian Qwen TTS ----

    fun qwenBody(model: String, text: String, voice: String): String = buildJsonObject {
        put("model", model)
        putJsonObject("input") {
            put("text", text)
            put("voice", voice)
        }
    }.toString()

    fun qwen(endpoint: String, model: String, apiKey: String) = PieceSynthesizer { text, voice, _ ->
        val request = Request.Builder().url(endpoint).header("Authorization", "Bearer $apiKey")
            .post(qwenBody(model, text, voice).toRequestBody(JSON)).build()
        val root = VendorHttp.jsonObject(request)
        root.path("code").string()?.takeIf { it.isNotEmpty() }?.let { code ->
            throw if (code.contains("Auth", true) || code.contains("ApiKey", true)) ModelError.Auth()
            else ModelError.Server(400, "$code ${root.path("message").string().orEmpty()}".trim())
        }
        val data = root.path("output", "audio", "data").string()?.takeIf { it.isNotEmpty() }
        val bytes = if (data != null) Base64.getDecoder().decode(data) else {
            val url = root.path("output", "audio", "url").string() ?: throw ModelError.BadResponse("no audio in response")
            VendorHttp.bytes(Request.Builder().url(url).build())
        }
        pcmOf(bytes, 24_000)
    }

    // ---- Chat completions that answer with audio (Xiaomi MiMo TTS) ----

    /** [endpoint] as given when it already names `chat/completions`, else that path under the API base. */
    fun chatCompletionsUrl(endpoint: String): String {
        val base = endpoint.trim().trimEnd('/')
        return if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
    }

    fun chatAudioBody(model: String, text: String, voice: String): String = buildJsonObject {
        put("model", model)
        putJsonArray("messages") {
            addJsonObject {
                put("role", "assistant")
                put("content", text)
            }
        }
        putJsonObject("audio") {
            put("format", "wav")
            if (voice.isNotBlank()) put("voice", voice)
        }
    }.toString()

    fun chatCompletionsAudio(endpoint: String, model: String, apiKey: String) = PieceSynthesizer { text, voice, _ ->
        val request = Request.Builder().url(chatCompletionsUrl(endpoint)).header("Authorization", "Bearer $apiKey")
            .post(chatAudioBody(model, text, voice).toRequestBody(JSON)).build()
        parseChatAudio(VendorHttp.jsonObject(request))
    }

    fun parseChatAudio(root: JsonObject): PcmAudio {
        val data = root.path("choices", 0, "message", "audio", "data").string()
            ?.takeIf { it.isNotEmpty() } ?: throw ModelError.BadResponse("no audio in response")
        return pcmOf(Base64.getDecoder().decode(data), 24_000)
    }

    // ---- MiniMax T2A ----

    fun miniMaxBody(model: String, text: String, voice: String, speed: Float): String = buildJsonObject {
        put("model", model)
        put("text", text)
        put("stream", false)
        putJsonObject("voice_setting") {
            put("voice_id", voice)
            put("speed", speed)
        }
        putJsonObject("audio_setting") {
            put("sample_rate", 24_000)
            put("format", "pcm")
            put("channel", 1)
        }
        put("output_format", "hex")
    }.toString()

    fun miniMax(endpoint: String, model: String, apiKey: String) = PieceSynthesizer { text, voice, speed ->
        val request = Request.Builder().url(endpoint).header("Authorization", "Bearer $apiKey")
            .post(miniMaxBody(model, text, voice, speed).toRequestBody(JSON)).build()
        parseMiniMax(VendorHttp.jsonObject(request))
    }

    fun parseMiniMax(root: JsonObject): PcmAudio {
        val status = root.path("base_resp", "status_code").long() ?: 0
        if (status != 0L) {
            val message = root.path("base_resp", "status_msg").string().orEmpty()
            throw when (status) {
                1004L, 2049L -> ModelError.Auth()
                1002L, 1039L -> ModelError.RateLimited(null)
                else -> ModelError.Server(400, "minimax $status $message".trim())
            }
        }
        val hex = root.path("data", "audio").string() ?: throw ModelError.BadResponse("no audio in response")
        val rate = root.path("extra_info", "audio_sample_rate").long()?.toInt() ?: 24_000
        return pcmOf(VendorHttp.hexToBytes(hex), rate)
    }

    // ---- ElevenLabs ----

    fun elevenLabs(model: String, apiKey: String) = PieceSynthesizer { text, voice, speed ->
        val body = buildJsonObject {
            put("text", text)
            put("model_id", model)
            putJsonObject("voice_settings") { put("speed", speed.coerceIn(0.7f, 1.2f)) }
        }.toString()
        val request = Request.Builder().url("https://api.elevenlabs.io/v1/text-to-speech/$voice?output_format=pcm_24000")
            .header("xi-api-key", apiKey).post(body.toRequestBody(JSON)).build()
        PcmAudio(VendorHttp.bytes(request), 24_000)
    }

    // ---- Deepgram ----

    fun deepgram(apiKey: String) = PieceSynthesizer { text, voice, _ ->
        val request = Request.Builder()
            .url("https://api.deepgram.com/v1/speak?model=$voice&encoding=linear16&sample_rate=24000&container=none")
            .header("Authorization", "Token $apiKey")
            .post(buildJsonObject { put("text", text) }.toString().toRequestBody(JSON)).build()
        PcmAudio(VendorHttp.bytes(request), 24_000)
    }

    // ---- Azure ----

    fun azureSsml(text: String, voice: String, speed: Float): String {
        val lang = voice.split('-').take(2).joinToString("-").ifBlank { "en-US" }
        val escaped = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val rate = ((speed - 1f) * 100).toInt()
        return "<speak version='1.0' xml:lang='$lang'><voice name='$voice'>" +
            "<prosody rate='${if (rate >= 0) "+" else ""}$rate%'>$escaped</prosody></voice></speak>"
    }

    fun azure(region: String, apiKey: String) = PieceSynthesizer { text, voice, speed ->
        val request = Request.Builder().url("https://$region.tts.speech.microsoft.com/cognitiveservices/v1")
            .header("Ocp-Apim-Subscription-Key", apiKey)
            .header("X-Microsoft-OutputFormat", "raw-24khz-16bit-mono-pcm")
            .header("User-Agent", "ezer")
            .post(azureSsml(text, voice, speed).toRequestBody("application/ssml+xml".toMediaType())).build()
        PcmAudio(VendorHttp.bytes(request), 24_000)
    }
}
