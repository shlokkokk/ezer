package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.KeyLedger
import com.shlok.ezer.core.model.StreamingTtsModel
import com.shlok.ezer.core.model.TtsAudioPart
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsError
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.model.TtsResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Response

/** `/audio/speech` as OpenAI has it. What is spoken is paid, so nothing is said twice after an answer that nobody understands. */
class OpenAiSpeechModel(
    baseUrl: String, apiKey: String?, private val model: String, override val capabilities: TtsCapabilities, http: OkHttpClient, headers: Map<String, String> = emptyMap(),
    keySupplier: (() -> String?)? = null, keyLedger: KeyLedger? = null, outside: Outside = Outside(),
) : StreamingTtsModel {
    override val name: String = model
    private val endpoint = endpointOf(baseUrl)
    private val official = endpoint?.host == OFFICIAL
    private val keys = Keys(apiKey, keySupplier, keyLedger)
    private val line = MediaLine(http, headers, ServiceErrors(model), outside)

    override suspend fun synthesize(request: TtsRequest): TtsResponse {
        capabilities.check(request, voiceOf(request))
        return order(request, request.format, emptyMap()) { RawSound(it).whole(asked = request.format == RAW) }
    }

    override fun streamAudio(request: TtsRequest): Flow<TtsAudioPart> = channelFlow<Result<TtsAudioPart>> {
        val end = runCatching {
            capabilities.check(request, voiceOf(request))
            speak(request) { part -> trySendBlocking(Result.success(part)).getOrThrow() }
        }.exceptionOrNull()
        if (end is CancellationException) throw end
        // As a value, so that the sound before it is still played.
        if (end != null) send(Result.failure(end))
    }.map { it.getOrThrow() }

    private suspend fun speak(request: TtsRequest, give: (TtsAudioPart) -> Unit) {
        val file = request.format.takeIf { it != RAW } ?: WHOLE
        if (RAW in capabilities.formats && file == WHOLE) {
            try {
                return order(request, RAW, mapOf("stream_format" to "audio")) { RawSound(it).readTo(give) }
            } catch (e: NoRawSound) {
                // The service made nothing yet. It only does not know this kind of request.
            }
        }
        give(TtsAudioPart.Complete(order(request, file, emptyMap()) { RawSound(it).whole(asked = false) }))
    }

    private fun voiceOf(request: TtsRequest): String? = request.voice ?: DEFAULT_VOICE.takeIf { official }

    private suspend fun <T> order(request: TtsRequest, format: String, more: Map<String, String>, read: (Response) -> T): T {
        val url = endpoint ?: throw TtsError.Unsupported("invalid base URL")
        val ask = MediaLine.Ask(url, MediaLine.body(buildJsonObject {
            put("model", model); put("input", request.text); put("voice", voiceOf(request)); put("response_format", format)
            more.forEach { (name, value) -> put(name, value) }
            request.speed?.let { put("speed", it) }
        }), timeoutSec = SPEECH_SEC)
        var begun = false
        return changingKeys(keys.inOrder(), keys.ledger, mayRetry = { !begun }) { key ->
            line.send(ask, key, { if (more.isNotEmpty() && it.refusesRaw()) NoRawSound() else it.error }) { response, _ ->
                begun = true
                if (!key.isNullOrEmpty()) keys.ledger?.accepted(key)
                read(response)
            }
        }
    }

    private fun Refused.refusesRaw() = status == 501 || names("response_format", "stream_format")

    companion object {
        private const val OFFICIAL = "api.openai.com"
        private const val DEFAULT_VOICE = "alloy"
        private const val RAW = "pcm"
        private const val WHOLE = "wav"

        fun endpointOf(baseUrl: String): HttpUrl? = "${baseUrl.trim().trimEnd('/')}/audio/speech".toHttpUrlOrNull()
    }
}

/** The service refused the fields for raw sound. */
private class NoRawSound : Exception()
