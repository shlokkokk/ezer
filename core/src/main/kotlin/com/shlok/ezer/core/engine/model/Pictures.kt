package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.GeneratedImage
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageError
import com.shlok.ezer.core.model.ImageReference
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ImageResponse
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Usage
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.RequestBody
import java.util.Base64

/** A picture as the service gave it: the data itself or a link to it. */
internal class MadePicture(val base64: String?, val link: String?, val words: String? = null)

internal class PictureAnswer(val pictures: List<MadePicture>, val usage: Usage?)

/** What is special about one kind of service. */
internal interface PictureDialect {
    fun url(request: ImageRequest): HttpUrl
    fun body(request: ImageRequest): RequestBody

    /** Throws the error that stands in an answer with a good status. */
    fun read(root: JsonObject): PictureAnswer
}

/**
 * Orders pictures. The order goes out once: when nobody knows whether it arrived, no other key is tried. When a picture is ready and only
 * loading it failed, the error is [ImageError.NotFetched].
 */
internal class PictureOrder(private val line: MediaLine, private val keys: Keys, private val dialect: PictureDialect, private val capabilities: ImageCapabilities) {
    suspend fun run(request: ImageRequest): ImageResponse {
        check(request)
        val maxBytes = request.count * MAX_BASE64 + MAX_REST
        val ask = MediaLine.Ask(dialect.url(request), dialect.body(request), maxBytes = maxBytes, timeoutSec = ORDER_SEC)
        // Only the order may move on to another key. Whatever happens to a finished picture says nothing about the key.
        val answer = changingKeys(keys.inOrder(), keys.ledger, mayRetry = { true }) { key ->
            dialect.read(line.json(ask, key)).also { if (!key.isNullOrEmpty()) keys.ledger?.accepted(key) }
        }
        if (answer.pictures.isEmpty()) throw ModelError.BadResponse("no image in response")
        val made = answer.pictures.map { try { Result.success(finish(it)) } catch (e: ImageError) { Result.failure(e) } }
        // All of them are paid, so those that came are given even when another one is lost.
        return ImageResponse(made.mapNotNull { it.getOrNull() }.ifEmpty { throw made.first().exceptionOrNull()!! }, answer.usage)
    }

    private fun check(request: ImageRequest) {
        val references = request.references.size
        when {
            request.prompt.isBlank() -> refuse("prompt is empty")
            request.count < 1 || request.count > capabilities.maxCount -> refuse("count must be 1-${capabilities.maxCount}")
            request.aspect !in capabilities.aspects -> refuse("aspect ${request.aspect.wire} is not supported by this model")
            references > 0 && !capabilities.supportsEdit -> refuse("this image model cannot edit images")
            references > capabilities.maxReferences -> refuse("at most ${capabilities.maxReferences} reference image(s)")
        }
    }

    private fun refuse(why: String): Nothing = throw ImageError.Unsupported(why)

    private suspend fun finish(made: MadePicture): GeneratedImage {
        val bytes = made.base64?.let(::decoded) ?: load(made.link ?: throw ImageError.BadImage("the service returned no image"))
        if (bytes.size > MAX_BYTES) throw ImageError.TooLarge(bytes.size.toLong())
        val head = PictureHead.of(bytes) ?: throw ImageError.BadImage("response is not a PNG, JPEG, WebP or GIF image")
        return GeneratedImage(bytes, head.mime, head.width, head.height, made.words)
    }

    private fun decoded(text: String): ByteArray {
        val plain = if (text.startsWith("data:")) text.substringAfter(',') else text
        if (plain.length > MAX_BASE64) throw ImageError.TooLarge(plain.length / 4 * 3L)
        return try { Base64.getMimeDecoder().decode(plain) } catch (e: IllegalArgumentException) { throw ImageError.BadImage("response is not valid base64") }
    }

    private suspend fun load(link: String): ByteArray {
        if (link.startsWith("data:")) return decoded(link)
        if (link.toHttpUrlOrNull() == null) throw ImageError.BadImage("image url is not http(s)")
        return try { line.download(link, MAX_BYTES, LOAD_SEC) } catch (e: ModelError) { throw ImageError.NotFetched(e) } catch (e: TooManyBytes) { throw ImageError.TooLarge(e.bytes) }
    }

    private companion object {
        const val MAX_BYTES = 20L * 1024 * 1024
        const val MAX_BASE64 = MAX_BYTES / 3 * 4 + 1024
        const val MAX_REST = 1024 * 1024L
        const val ORDER_SEC = 600
        const val LOAD_SEC = 300
    }
}

internal fun ImageReference.dataUrl(): String = "data:$mime;base64,${Base64.getEncoder().encodeToString(bytes)}"
