package com.shlok.ezer.channel

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.IOException

data class PreparedInboundImage(val bytes: ByteArray, val extension: String)

fun prepareInboundImage(bytes: ByteArray, extension: String): PreparedInboundImage {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val width = bounds.outWidth
    val height = bounds.outHeight
    if (width <= 0 || height <= 0 || width.toLong() * height > 64L * 1024 * 1024)
        throw IOException("Invalid image dimensions")
    var sample = 1
    // Round up: an odd dimension such as 8193 must not decode to 4097 at sample=2.
    while ((width + sample - 1) / sample > 4096 || (height + sample - 1) / sample > 4096 ||
        ((width + sample - 1) / sample).toLong() * ((height + sample - 1) / sample) > 8L * 1024 * 1024) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    var bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        ?: throw IOException("Cannot decode image")
    try {
        if (sample == 1 && bytes.size <= MODEL_IMAGE_BYTES && extension in setOf("png", "jpg", "jpeg", "webp"))
            return PreparedInboundImage(bytes, extension)
        val png = bitmap.hasAlpha()
        while (true) {
            val output = ByteArrayOutputStream()
            if (!bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, output))
                throw IOException("Cannot prepare image")
            if (output.size() <= MODEL_IMAGE_BYTES)
                return PreparedInboundImage(output.toByteArray(), if (png) "png" else "jpg")
            val smaller = Bitmap.createScaledBitmap(bitmap, (bitmap.width / 2).coerceAtLeast(1),
                (bitmap.height / 2).coerceAtLeast(1), true)
            if (smaller === bitmap) throw IOException("Cannot fit image into task input")
            bitmap.recycle()
            bitmap = smaller
        }
    } finally { bitmap.recycle() }
}

fun inboundImageExtension(contentType: String?, filename: String, fallback: String = "jpg"): String {
    val fromName = filename.lowercase().substringAfterLast('.', "").takeIf { it in IMAGE_EXTENSIONS }
    val type = contentType?.lowercase().orEmpty()
    return fromName ?: type.takeIf { it.startsWith("image/") && it.length > "image/".length }
        ?.removePrefix("image/")?.substringBefore(';') ?: fallback
}

fun withInboundExtension(name: String, extension: String): String = name.substringBeforeLast('.', name) + "." + extension

private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif")
private const val MODEL_IMAGE_BYTES = 5 * 1024 * 1024
