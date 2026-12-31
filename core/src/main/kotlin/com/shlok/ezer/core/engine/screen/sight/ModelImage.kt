package com.shlok.ezer.core.engine.screen.sight

import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.screen.vision.ImageOps
import java.nio.ByteBuffer
import java.util.Base64
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException

/** The one way in which a picture goes to a model: small enough, as a JPEG. */
object ModelImage {
    const val MAX_SIDE: Int = 1280
    const val QUALITY: Int = 80

    /** For callers that have none of their own. Set when the app starts. */
    @Volatile var installed: ImageOps? = null

    /** The picture, or a note that it could not be read. */
    fun part(img: ByteArray, ops: ImageOps?, screenshotId: Int? = null): Part {
        val coder = ops ?: installed ?: return raw(img, screenshotId)
        val jpeg = orNull { coder.toJpeg(img, MAX_SIDE, QUALITY) } ?: return Part.Text(Feedback["image_unreadable"])
        val (w, h) = orNull { coder.size(jpeg) } ?: (0 to 0)
        return Part.Image(Base64.getEncoder().encodeToString(jpeg), "image/jpeg", w, h, screenshotId)
    }

    /** How large a picture of [w] times [h] is when it goes to a model. */
    fun scaled(w: Int, h: Int): Pair<Int, Int> {
        val longest = max(w, h)
        if (longest <= MAX_SIDE) return w to h
        fun side(v: Int) = (v.toDouble() * MAX_SIDE / longest).roundToInt().coerceAtLeast(1)
        return side(w) to side(h)
    }

    private fun raw(img: ByteArray, screenshotId: Int?): Part {
        fun starts(text: String, at: Int = 0) = img.size >= at + text.length && text.indices.all { img[at + it] == text[it].code.toByte() }
        val mime = when {
            img.size > 2 && img[0] == 0xFF.toByte() && img[1] == 0xD8.toByte() -> "image/jpeg"
            starts("RIFF") && starts("WEBP", 8) -> "image/webp"
            starts("GIF8") -> "image/gif"
            else -> "image/png"
        }
        val (w, h) = if (img.size >= PNG_HEAD && starts("PNG", 1)) ByteBuffer.wrap(img, PNG_SIZE_AT, 8).let { it.int to it.int } else 0 to 0
        return Part.Image(Base64.getEncoder().encodeToString(img), mime, w, h, screenshotId)
    }

    private fun <T> orNull(act: () -> T): T? = try { act() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    private const val PNG_SIZE_AT = 16
    private const val PNG_HEAD = 24
}
