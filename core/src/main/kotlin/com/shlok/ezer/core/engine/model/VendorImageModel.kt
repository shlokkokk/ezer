package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageDialect
import com.shlok.ezer.core.model.ImageModel
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ImageResponse
import com.shlok.ezer.core.model.KeyLedger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.RequestBody

/** Services that have their own way to ask for pictures. */
class VendorImageModel(
    dialect: ImageDialect, baseUrl: String, apiKey: String?, model: String, override val capabilities: ImageCapabilities, http: OkHttpClient,
    headers: Map<String, String> = emptyMap(), keySupplier: (() -> String?)? = null, keyLedger: KeyLedger? = null, outside: Outside = Outside(),
) : ImageModel {
    override val name: String = model
    private val order = PictureOrder(
        MediaLine(http, headers, ServiceErrors(model), outside), Keys(apiKey, keySupplier, keyLedger), VendorPictures.of(dialect, baseUrl.trim().trimEnd('/'), model), capabilities,
    )

    override suspend fun generate(request: ImageRequest): ImageResponse = order.run(request)
}

/** What each service can do. */
fun ImageDialect.abilities(model: String): ImageCapabilities {
    fun able(references: Int, count: Int, aspects: Set<ImageAspect> = ImageAspect.entries.toSet()) = ImageCapabilities(references > 0, references, count, aspects)
    return when (this) {
        ImageDialect.DashScope -> able(if (model.startsWith("wan2.7")) 9 else 0, 4)
        ImageDialect.Seedream -> able(10, 1)
        ImageDialect.Zhipu -> able(0, 1)
        ImageDialect.SiliconFlow -> if ("Edit" in model) able(1, 1, setOf(ImageAspect.Square)) else able(0, 1)
        ImageDialect.MiniMax -> able(0, 4)
        ImageDialect.Xai -> able(5, 4)
    }
}

/** [sizes] stand in the order of [ImageAspect]. */
private abstract class VendorPictures(private val address: String, protected val errors: VendorErrors, private vararg val sizes: String) : PictureDialect {
    override fun url(request: ImageRequest): HttpUrl = MediaLine.url(address)
    override fun body(request: ImageRequest): RequestBody = MediaLine.body(buildJsonObject { fields(request) })
    abstract fun JsonObjectBuilder.fields(request: ImageRequest)

    protected fun size(request: ImageRequest) = sizes[request.aspect.ordinal]

    override fun read(root: JsonObject): PictureAnswer {
        errors.check(root)
        return PictureAnswer(pictures(root), tokensOf(root))
    }

    protected open fun pictures(root: JsonObject): List<MadePicture> = picturesIn(root, "data")

    companion object {
        fun of(dialect: ImageDialect, base: String, model: String): PictureDialect = when (dialect) {
            ImageDialect.DashScope -> DashScope(base, model)
            ImageDialect.Seedream -> Seedream(base, model)
            ImageDialect.Zhipu -> Zhipu(base, model)
            ImageDialect.SiliconFlow -> SiliconFlow(base, model)
            ImageDialect.MiniMax -> MiniMax(base, model)
            ImageDialect.Xai -> Xai(base, model)
        }
    }

    /** Pictures have their own path, whatever path of this host is set for chats. */
    private class DashScope(base: String, private val model: String) :
        VendorPictures(MediaLine.url(base).resolve("/api/v1").toString() + "/services/aigc/multimodal-generation/generation", VendorErrors.DashScope(model), "1280*1280", "1104*1656", "1656*1104", "1080*1920", "1920*1080") {
        override fun JsonObjectBuilder.fields(request: ImageRequest) {
            put("model", model)
            putJsonObject("input") {
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "user")
                        putJsonArray("content") {
                            addJsonObject { put("text", request.prompt) }
                            for (reference in request.references) addJsonObject { put("image", reference.dataUrl()) }
                        }
                    }
                }
            }
            putJsonObject("parameters") { put("size", size(request)); put("n", request.count); put("watermark", false) }
        }

        override fun pictures(root: JsonObject): List<MadePicture> {
            val output = root.obj("output") ?: return emptyList()
            val links = output.objects("choices").flatMap { it.obj("message")?.objects("content").orEmpty() }.mapNotNull { it.str("image") }
            return links.map { MadePicture(null, it) }
        }
    }

    private class Seedream(base: String, private val model: String) : VendorPictures("$base/images/generations", VendorErrors.Plain(model), "2048x2048", "1664x2496", "2496x1664", "1440x2560", "2560x1440") {
        override fun JsonObjectBuilder.fields(request: ImageRequest) {
            put("model", model); put("prompt", request.prompt); put("size", size(request)); put("response_format", "b64_json"); put("watermark", false)
            if (request.references.isNotEmpty()) put("image", JsonArray(request.references.map { JsonPrimitive(it.dataUrl()) }))
        }
    }

    private class Zhipu(base: String, private val model: String) : VendorPictures("$base/images/generations", VendorErrors.Plain(model), "1280x1280", "1056x1568", "1568x1056", "960x1728", "1728x960") {
        override fun JsonObjectBuilder.fields(request: ImageRequest) {
            put("model", model); put("prompt", request.prompt); put("size", size(request))
        }
    }

    private class SiliconFlow(base: String, private val model: String) : VendorPictures("$base/images/generations", VendorErrors.Plain(model), "1328x1328", "1056x1584", "1584x1056", "928x1664", "1664x928") {
        override fun JsonObjectBuilder.fields(request: ImageRequest) {
            put("model", model); put("prompt", request.prompt); put("image_size", size(request))
            request.references.firstOrNull()?.let { put("image", it.dataUrl()) }
        }

        override fun pictures(root: JsonObject) = picturesIn(root, "images").ifEmpty { picturesIn(root, "data") }
    }

    private class MiniMax(base: String, private val model: String) : VendorPictures("$base/image_generation", VendorErrors.MiniMax(model)) {
        override fun JsonObjectBuilder.fields(request: ImageRequest) {
            put("model", model); put("prompt", request.prompt); put("aspect_ratio", request.aspect.wire); put("n", request.count); put("response_format", "base64")
        }

        override fun pictures(root: JsonObject): List<MadePicture> {
            val data = root.obj("data") ?: return emptyList()
            fun texts(field: String) = (data[field] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { text -> text.isString }?.content }
            return texts("image_base64").map { MadePicture(it, null) }.ifEmpty { texts("image_urls").map { MadePicture(null, it) } }
        }
    }

    private class Xai(private val base: String, private val model: String) : VendorPictures("$base/images/generations", VendorErrors.Plain(model)) {
        override fun url(request: ImageRequest): HttpUrl = if (request.references.isEmpty()) super.url(request) else MediaLine.url("$base/images/edits")

        override fun JsonObjectBuilder.fields(request: ImageRequest) {
            put("model", model); put("prompt", request.prompt); put("n", request.count); put("response_format", "b64_json"); put("aspect_ratio", request.aspect.wire)
            val pictures = request.references.map { reference -> buildJsonObject { put("type", "image_url"); put("url", reference.dataUrl()) } }
            if (pictures.size == 1) put("image", pictures[0]) else if (pictures.isNotEmpty()) put("images", JsonArray(pictures))
        }
    }
}
