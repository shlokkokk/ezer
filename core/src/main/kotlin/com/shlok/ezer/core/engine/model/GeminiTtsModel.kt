package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.KeyLedger
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsError
import com.shlok.ezer.core.model.TtsModel
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.model.TtsResponse
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import java.util.Base64

/** The voices of Google. They send raw sound, which is packed into a WAV file. */
class GeminiTtsModel(
    baseUrl: String = "https://generativelanguage.googleapis.com", apiKey: String, model: String, override val capabilities: TtsCapabilities, http: OkHttpClient,
    headers: Map<String, String> = emptyMap(), keySupplier: (() -> String?)? = null, keyLedger: KeyLedger? = null, outside: Outside = Outside(),
) : TtsModel {
    override val name: String = model
    private val address = GeminiMedia.url(baseUrl, model)
    private val keys = Keys(apiKey, keySupplier, keyLedger)
    private val line = MediaLine(http, headers, ServiceErrors(model), outside, GeminiMedia.login)

    override suspend fun synthesize(request: TtsRequest): TtsResponse {
        val voice = request.voice.orEmpty()
        capabilities.check(request, request.voice, format = null)
        val ask = MediaLine.Ask(MediaLine.url(address), MediaLine.body(body(request.text, voice)), maxBytes = MAX_SOUND * 2, timeoutSec = SPEECH_SEC)
        val root = changingKeys(keys.inOrder(), keys.ledger, mayRetry = { true }) { key ->
            line.json(ask, key).also { if (!key.isNullOrEmpty()) keys.ledger?.accepted(key) }
        }
        return read(root)
    }

    private fun body(text: String, voice: String): JsonObject = buildJsonObject {
        putJsonArray("contents") { addJsonObject { putJsonArray("parts") { addJsonObject { put("text", text) } } } }
        putJsonObject("generationConfig") {
            putJsonArray("responseModalities") { add("AUDIO") }
            putJsonObject("speechConfig") { putJsonObject("voiceConfig") { putJsonObject("prebuiltVoiceConfig") { put("voiceName", voice) } } }
        }
    }

    private fun read(root: JsonObject): TtsResponse {
        val (mime, text) = GeminiMedia.parts(root).flatten().firstNotNullOfOrNull(GeminiMedia::data) ?: throw ModelError.BadResponse("no audio in response")
        if (text.length > MAX_SOUND / 3 * 4 + 4) throw TtsError.TooLarge(text.length / 4 * 3L)
        val sound = try { Base64.getMimeDecoder().decode(text) } catch (e: IllegalArgumentException) { throw TtsError.BadAudio("the audio data cannot be read") }
        if (SoundHead.mimeOf(sound) != null && !raw(mime)) return soundOf(sound)
        val rate = number(mime, "rate", USUAL_RATE).takeIf { it in RATES } ?: USUAL_RATE
        val channels = number(mime, "channels", 1).takeIf { it in 1..2 } ?: 1
        val whole = sound.size - sound.size % (channels * 2)
        if (whole == 0) throw TtsError.BadAudio("the audio is empty")
        return TtsResponse(Pcm16.wav(sound.copyOf(whole), rate, channels), "audio/wav", rate)
    }

    private fun raw(mime: String) = mime.lowercase().let { "l16" in it || "pcm" in it }
    private fun number(mime: String, name: String, usual: Int): Int = Regex("(?i)\\b$name=\"?(\\d+)").find(mime)?.let { it.groupValues[1].toIntOrNull() ?: 0 } ?: usual

    private companion object {
        const val USUAL_RATE = 24_000
        val RATES = 4_000..192_000
    }
}
