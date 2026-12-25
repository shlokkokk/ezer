package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.scalar
import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageModel
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ImageResponse
import com.shlok.ezer.core.model.KeyLedger
import com.shlok.ezer.core.model.ModelError
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import java.util.Base64

/** The models of Google that draw while they talk. */
class GeminiImageModel(
    baseUrl: String = "https://generativelanguage.googleapis.com", apiKey: String, model: String, override val capabilities: ImageCapabilities, http: OkHttpClient,
    headers: Map<String, String> = emptyMap(), keySupplier: (() -> String?)? = null, keyLedger: KeyLedger? = null, outside: Outside = Outside(),
) : ImageModel {
    override val name: String = model
    private val order = PictureOrder(MediaLine(http, headers, ServiceErrors(model), outside, GeminiMedia.login), Keys(apiKey, keySupplier, keyLedger), GeminiPictures(GeminiMedia.url(baseUrl, model)), capabilities)

    override suspend fun generate(request: ImageRequest): ImageResponse = order.run(request)
}

private class GeminiPictures(private val address: String) : PictureDialect {
    override fun url(request: ImageRequest): HttpUrl = MediaLine.url(address)

    override fun body(request: ImageRequest): RequestBody = MediaLine.body(buildJsonObject {
        putJsonArray("contents") {
            addJsonObject {
                put("role", "user")
                putJsonArray("parts") {
                    for (reference in request.references) addJsonObject {
                        putJsonObject("inlineData") { put("mimeType", reference.mime); put("data", Base64.getEncoder().encodeToString(reference.bytes)) }
                    }
                    addJsonObject { put("text", request.prompt) }
                }
            }
        }
        putJsonObject("generationConfig") {
            putJsonArray("responseModalities") { add("TEXT"); add("IMAGE") }
            if (request.count > 1) put("candidateCount", request.count)
            putJsonObject("imageConfig") { put("aspectRatio", request.aspect.wire) }
        }
    })

    override fun read(root: JsonObject): PictureAnswer {
        val pictures = GeminiMedia.parts(root).flatMap { parts ->
            val words = parts.filter { it.scalar("thought") != "true" }.mapNotNull { it.str("text") }.joinToString("").trim().ifEmpty { null }
            parts.filter { it.scalar("thought") != "true" }.mapNotNull { GeminiMedia.data(it)?.second }.map { MadePicture(it, null, words) }
        }
        val usage = root.obj("usageMetadata")?.let(::geminiUsage)
        return PictureAnswer(pictures, usage)
    }
}

/** What pictures and speech of Google have in common. */
internal object GeminiMedia {
    val login: okhttp3.Request.Builder.(String) -> Unit = { checkedHeader("x-goog-api-key", it) }

    fun url(baseUrl: String, model: String) =
        "${baseUrl.trim().trimEnd('/').removeSuffix("/v1beta").trimEnd('/')}/v1beta/models/${model.removePrefix("models/")}:generateContent"

    /** The parts of each candidate. Content that was refused is an error. */
    fun parts(root: JsonObject): List<List<JsonObject>> {
        if (!root.obj("promptFeedback")?.str("blockReason").isNullOrEmpty()) throw ModelError.ContentRefused()
        val candidates = root.objects("candidates")
        val parts = candidates.map { it.obj("content")?.objects("parts").orEmpty() }
        if (parts.all { all -> all.none { data(it) != null } } && candidates.any { it.str("finishReason") in REFUSED }) throw ModelError.ContentRefused()
        return parts
    }

    /** Type and base64 text. */
    fun data(part: JsonObject): Pair<String, String>? = (part.obj("inlineData") ?: part.obj("inline_data"))?.let { data ->
        (data.str("mimeType") ?: data.str("mime_type")).orEmpty() to (data.str("data") ?: return null)
    }

    private val REFUSED = GeminiReply.REFUSED + "IMAGE_PROHIBITED_CONTENT" + "IMAGE_RECITATION"
}
