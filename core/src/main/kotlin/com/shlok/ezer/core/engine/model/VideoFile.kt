package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import kotlinx.coroutines.delay
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Response
import okio.Buffer
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream

/** Loads a finished video from its link. The video is paid, so a line that breaks is picked up where it broke. The link gets no key. */
class VideoFile(private val http: OkHttpClient) {
    /** Writes the video to [file] and gives its size. Fails with [ModelError], and then [file] is gone. */
    suspend fun load(link: String, file: File, maxBytes: Long = MAX_BYTES): Long {
        val url = link.toHttpUrlOrNull() ?: throw ModelError.BadResponse("The link to the video is not valid")
        val line = MediaLine(http, emptyMap(), ServiceErrors(""), Outside())
        var done = false
        try {
            return DiskPlace(file).use { place ->
                loadWhole(place, maxBytes) { extra, read -> line.open(url, extra, LOAD_SEC, read) }
                place.size
            }.also { done = true }
        } catch (e: TooManyBytes) {
            throw ModelError.BadResponse("The video is larger than ${maxBytes / 1_000_000} MB")
        } finally {
            if (!done) file.delete()
        }
    }

    companion object {
        const val MAX_BYTES = 300_000_000L
        internal const val LOAD_SEC = 30 * 60
    }
}

/** Where the bytes of a download go. */
internal interface LoadPlace {
    val size: Long
    fun add(bytes: Buffer)
    fun clear()
}

internal class MemoryPlace : LoadPlace {
    val bytes = Buffer()
    override val size get() = bytes.size
    override fun add(bytes: Buffer) { this.bytes.write(bytes, bytes.size) }
    override fun clear() = bytes.clear()
}

private class DiskPlace(file: File) : LoadPlace, Closeable {
    private val out = FileOutputStream(file)
    override val size get() = out.channel.position()
    override fun add(bytes: Buffer) { bytes.writeTo(out) }
    override fun clear() { out.channel.truncate(0) }
    override fun close() {
        out.fd.sync()
        out.close()
    }
}

/** [open] sends one request with these extra headers. It is sent again, for the missing rest only if the server can do that. */
internal suspend fun loadWhole(place: LoadPlace, maxBytes: Long, open: suspend (Map<String, String>, (Response) -> Unit) -> Unit) {
    var tag: String? = null
    var total = -1L
    fun take(response: Response) {
        when (response.code) {
            200 -> {
                place.clear()
                tag = response.header("ETag")?.takeUnless { it.startsWith("W/") }
                total = response.body!!.contentLength()
            }
            206 -> if (response.header("Content-Range")?.substringAfter(' ')?.trim() != "${place.size}-${total - 1}/$total") {
                place.clear()
                throw ModelError.Network()
            }
            else -> throw ModelError.Server(response.code)
        }
        if (total > maxBytes) throw TooManyBytes(total)
        val source = response.body!!.source()
        val piece = Buffer()
        while (source.read(piece, PIECE) >= 0) {
            place.add(piece)
            if (place.size > maxBytes) throw TooManyBytes(place.size)
        }
        if (total >= 0 && place.size != total) throw ModelError.Network()
    }
    for (wait in WAITS + null) {
        val rest = if (place.size in 1 until total) mapOf("Range" to "bytes=${place.size}-") + (tag?.let { mapOf("If-Range" to it) }.orEmpty()) else emptyMap()
        try {
            // Packed bytes could not be continued in the middle.
            return open(rest + ("Accept-Encoding" to "identity"), ::take)
        } catch (e: ModelError) {
            val passes = e is ModelError.Network || e is ModelError.RateLimited || (e is ModelError.Server && (e.status >= 500 || e.status in EARLY)) || e is ModelError.ModelNotFound
            if (e is ModelError.Server && e.status == 416) place.clear() else if (!passes) throw e
            delay(wait ?: throw e)
        }
    }
}

private const val PIECE = 64 * 1024L
private val WAITS = listOf<Long?>(1_000, 3_000, 10_000, 20_000, 30_000)

/** The file may need a moment until it can be loaded everywhere. */
private val EARLY = setOf(404, 408, 425, 429)
