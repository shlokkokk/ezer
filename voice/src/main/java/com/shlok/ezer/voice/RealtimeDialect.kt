package com.shlok.ezer.voice

import java.util.UUID
import okhttp3.HttpUrl
import okhttp3.Request

/**
 * Services that speak OpenAI's realtime protocol with small differences of their own. The address tells which one it is;
 * an unknown address gets the plain protocol.
 */
enum class RealtimeDialect(
    /** The model that writes down what the user says. Null leaves it to the service. */
    val transcriptionModel: String? = null,
    /** Voice and turn taking stand at the top of the settings instead of under audio. */
    val flatVoice: Boolean = false,
    /** The model is named in the address. Otherwise it is named in the settings. */
    val modelInUrl: Boolean = true,
    private val header: (key: String) -> Pair<String, String> = { "Authorization" to "Bearer $it" },
    val voices: List<String>? = null,
) {
    OpenAi(transcriptionModel = OpenAiCallProtocol.TRANSCRIBE_MODEL),
    Azure(header = { "api-key" to it }),
    Xai(
        transcriptionModel = "grok-transcribe", flatVoice = true,
        voices = listOf("eve", "ara", "leo", "rex", "sal", "luna", "orion", "iris", "atlas", "zenith", "celeste", "cosmo"),
    ),
    Inworld(
        transcriptionModel = "inworld/inworld-stt-1", modelInUrl = false, header = { "Authorization" to "Basic $it" },
        voices = listOf("Clive", "Sarah"),
    ),
    Compatible,
    ;

    fun authorization(key: String): Pair<String, String> = header(key)

    fun request(url: HttpUrl, key: String): Request = header(key).let { (name, value) -> Request.Builder().url(url).header(name, value).build() }

    /** Inworld wants a name for every conversation in its address. */
    fun address(url: HttpUrl): HttpUrl = if (this != Inworld) url else url.newBuilder()
        .setQueryParameter("key", "ezer-${UUID.randomUUID()}").setQueryParameter("protocol", "realtime").build()

    companion object {
        const val XAI_ENDPOINT = "wss://api.x.ai/v1/realtime"
        const val INWORLD_ENDPOINT = "wss://api.inworld.ai/api/v1/realtime/session"

        fun of(host: String): RealtimeDialect = when {
            host == "api.openai.com" -> OpenAi
            host == "api.x.ai" -> Xai
            host == "api.inworld.ai" -> Inworld
            host.endsWith(".openai.azure.com") || host.endsWith(".cognitiveservices.azure.com") || host.endsWith(".services.ai.azure.com") -> Azure
            else -> Compatible
        }

        fun at(endpoint: String): RealtimeDialect = of(endpoint.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore(':').lowercase())
    }
}
