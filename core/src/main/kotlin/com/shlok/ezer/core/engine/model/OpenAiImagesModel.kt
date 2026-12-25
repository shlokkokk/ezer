package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageModel
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ImageResponse
import com.shlok.ezer.core.model.KeyLedger
import com.shlok.ezer.core.model.Usage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/** `/images/generations` and `/images/edits` as OpenAI has them. */
class OpenAiImagesModel(
    baseUrl: String, apiKey: String?, model: String, override val capabilities: ImageCapabilities, http: OkHttpClient, headers: Map<String, String> = emptyMap(),
    keySupplier: (() -> String?)? = null, keyLedger: KeyLedger? = null, outside: Outside = Outside(),
) : ImageModel {
    override val name: String = model
    private val order = PictureOrder(MediaLine(http, headers, ServiceErrors(model), outside), Keys(apiKey, keySupplier, keyLedger), OpenAiPictures(baseUrl, model), capabilities)

    override suspend fun generate(request: ImageRequest): ImageResponse = order.run(request)
}

private class OpenAiPictures(private val baseUrl: String, private val model: String) : PictureDialect {
    override fun url(request: ImageRequest): HttpUrl = MediaLine.url("${baseUrl.trim().trimEnd('/')}/images/${if (request.references.isEmpty()) "generations" else "edits"}")

    override fun body(request: ImageRequest): RequestBody = if (request.references.isEmpty()) MediaLine.body(buildJsonObject {
        put("model", model)
        put("prompt", request.prompt)
        put("n", request.count)
        size(request.aspect)?.let { put("size", it) }
    }) else MultipartBody.Builder().setType(MultipartBody.FORM).apply {
        addFormDataPart("model", model)
        addFormDataPart("prompt", request.prompt)
        addFormDataPart("n", request.count.toString())
        size(request.aspect)?.let { addFormDataPart("size", it) }
        val field = if (request.references.size == 1) "image" else "image[]"
        request.references.forEachIndexed { at, reference ->
            addFormDataPart(field, "reference-${at + 1}.${reference.mime.substringAfter('/').replace("jpeg", "jpg")}", reference.bytes.toRequestBody(reference.mime.toMediaTypeOrNull()))
        }
    }.build()

    /** Null leaves the size to the service. It has none for the narrow ones. */
    private fun size(aspect: ImageAspect): String? = when (aspect) {
        ImageAspect.Square -> "1024x1024"
        ImageAspect.Portrait -> "1024x1536"
        ImageAspect.Landscape -> "1536x1024"
        ImageAspect.Tall, ImageAspect.Wide -> null
    }

    override fun read(root: JsonObject) = PictureAnswer(picturesIn(root, "data"), tokensOf(root))
}

/** A list of entries with the data or a link, as most services send it. */
internal fun picturesIn(root: JsonObject, field: String): List<MadePicture> =
    root.objects(field).mapNotNull { one -> MadePicture(one.str("b64_json"), one.str("url"), one.str("revised_prompt")).takeIf { it.base64 != null || it.link != null } }

internal fun tokensOf(root: JsonObject): Usage? = root.obj("usage")?.let { usage ->
    usageOf(usage.count("input_tokens") ?: usage.count("prompt_tokens"), usage.count("output_tokens") ?: usage.count("completion_tokens"), usage.obj("input_tokens_details")?.count("cached_tokens"), null)
}
