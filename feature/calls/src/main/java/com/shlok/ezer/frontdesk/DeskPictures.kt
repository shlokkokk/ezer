package com.shlok.ezer.frontdesk

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.calls
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Pictures for an AI on a computer. [max] bytes are the most that is ever read of one into memory. */
internal object DeskPictures {
    private const val MAX_SIDE = 2048
    private const val QUALITY = 85

    /** The picture itself, or a smaller copy when it is over [max]. [open] is called again for the copy. */
    fun read(name: String, mime: String, size: Long?, max: Int, open: () -> InputStream): ExternalDesk.FileChunk {
        val bytes = open().use { ExternalDeskEntry.chunk(it, 0, max + 1) }
        if (bytes.size <= max) return ExternalDesk.FileChunk(name, mime, size ?: 0, null, 0, bytes, null)
        val copy = smaller(max, open) ?: throw ExternalDesk.Refused(S.calls.externalPictureTooLarge)
        return ExternalDesk.FileChunk(name, "image/jpeg", size ?: 0, null, 0, copy, null, smaller = true)
    }

    private fun smaller(max: Int, open: () -> InputStream): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE) sample *= 2
        val decoded = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
        var bitmap = upright(decoded, runCatching { open().use(::turned) }.getOrDefault(0f))
        try {
            while (true) {
                val out = ByteArrayOutputStream()
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)) return null
                if (out.size() <= max) return out.toByteArray()
                if (bitmap.width == 1 && bitmap.height == 1) return null
                val half = Bitmap.createScaledBitmap(bitmap, (bitmap.width / 2).coerceAtLeast(1), (bitmap.height / 2).coerceAtLeast(1), true)
                bitmap.recycle()
                bitmap = half
            }
        } finally {
            bitmap.recycle()
        }
    }

    /** JPEG has no transparency and the copy loses the camera's note on how it was held, so both are drawn in. */
    private fun upright(src: Bitmap, degrees: Float): Bitmap {
        if (degrees == 0f && !src.hasAlpha()) return src
        val turned = if (degrees == 0f) src else Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(degrees) }, true)
        if (turned !== src) src.recycle()
        val out = Bitmap.createBitmap(turned.width, turned.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply { drawColor(Color.WHITE); drawBitmap(turned, 0f, 0f, null) }
        turned.recycle()
        return out
    }

    private fun turned(input: InputStream): Float =
        when (ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
}
