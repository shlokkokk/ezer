package com.shlok.ezer.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.shlok.ezer.settings.FeatureFlags
import java.io.File
import java.io.IOException
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LogoCrop(val left: Int, val top: Int, val side: Int)

object LogoImage {
    const val SIDE = 512
    private const val DIR = "logo"
    private const val FILE = "logo.webp"

    private fun file(context: Context) = File(File(context.filesDir, DIR), FILE)

    fun squareCrop(width: Int, height: Int): LogoCrop {
        val side = min(width, height)
        return LogoCrop((width - side) / 2, (height - side) / 2, side)
    }

    
    suspend fun import(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val decoded = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val scale = min(1f, SIDE.toFloat() / min(w, h))
                decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (e: IOException) {
            return@withContext false
        } catch (e: RuntimeException) {
            return@withContext false
        }
        val crop = squareCrop(decoded.width, decoded.height)
        val square = Bitmap.createBitmap(decoded, crop.left, crop.top, crop.side, crop.side)
        if (square !== decoded) decoded.recycle()
        val target = file(context)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "$FILE.tmp")
        val written = try {
            tmp.outputStream().use { square.compress(lossyWebp(), 90, it) }
        } catch (e: IOException) {
            false
        } finally {
            square.recycle()
        }
        if (!written || !tmp.renameTo(target)) {
            tmp.delete()
            return@withContext false
        }
        cached = null
        FeatureFlags.get(context).setLogoVersion(System.currentTimeMillis())
        true
    }

    
    fun clear(context: Context) {
        FeatureFlags.get(context).setLogoVersion(0L)
        file(context).delete()
        cached = null
    }

    
    @Volatile private var cached: Pair<Long, ImageBitmap>? = null

    fun cachedFor(version: Long): ImageBitmap? = cached?.takeIf { it.first == version }?.second

    
    fun load(context: Context, version: Long): ImageBitmap? {
        if (version == 0L) return null
        cachedFor(version)?.let { return it }
        val bitmap = BitmapFactory.decodeFile(file(context).path) ?: return null
        return bitmap.asImageBitmap().also { cached = version to it }
    }
}
