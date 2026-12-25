package com.shlok.ezer.core.engine.channels

import com.shlok.ezer.core.engine.net.awaitBody
import com.shlok.ezer.core.engine.net.newCallSentOnce
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI

/**
 * Shared HTTP safety helpers for all messaging channels:
 * - mutating calls disable OkHttp retries and use [newCallSentOnce] (fixes F1)
 * - body reads run via [awaitBody] so dropped streams fail cleanly and cancel promptly (fixes F2)
 * - downloads enforce byte limits before and during streaming
 */
internal object ChannelHttp {

    fun sendOnceClient(base: OkHttpClient): OkHttpClient =
        base.newBuilder().retryOnConnectionFailure(false).build()

    fun newSendOnceCall(base: OkHttpClient, request: Request): Call =
        sendOnceClient(base).newCallSentOnce(request)

    suspend fun <T> executeSendOnce(
        client: OkHttpClient,
        request: Request,
        timeoutSec: Int? = null,
        read: (Response) -> T,
    ): T = newSendOnceCall(client, request).awaitBody(timeoutSec, read)

    suspend fun <T> executeRead(
        client: OkHttpClient,
        request: Request,
        timeoutSec: Int? = null,
        read: (Response) -> T,
    ): T = client.newCall(request).awaitBody(timeoutSec, read)

    /**
     * Sends part [index] of [count] of a long text. Once the first part has arrived a failure is no clean refusal any
     * more: reported as one, the whole text would be sent again and the first part would arrive twice.
     */
    suspend fun <T> sendPart(index: Int, count: Int, send: suspend () -> T): T = try {
        send()
    } catch (e: IOException) {
        if (index == 0) throw e
        throw IOException("Only the first $index of $count parts arrived: ${e.message}", e)
    }

    /** Waits for the end of a live connection. After closing it ourselves the other side gets [OWN_CLOSE_MS] to say goodbye. */
    suspend fun failureOf(end: CompletableDeferred<Throwable?>, closedByUs: Boolean): Throwable? =
        if (!closedByUs) end.await()
        else {
            withTimeoutOrNull(OWN_CLOSE_MS) { end.await() }
            null
        }

    fun readBytesLimited(response: Response, maxBytes: Long, label: String): ByteArray {
        val declared = response.header("Content-Length")?.trim()?.toLongOrNull()
        if (declared != null && declared > maxBytes) {
            throw IOException("$label exceeds max size ($declared > $maxBytes bytes)")
        }
        val body = response.body ?: return ByteArray(0)
        val contentLen = body.contentLength()
        if (contentLen > maxBytes) {
            throw IOException("$label exceeds max size ($contentLen > $maxBytes bytes)")
        }
        return readStreamLimited(body.byteStream(), maxBytes, label)
    }

    fun readStreamLimited(input: InputStream, maxBytes: Long, label: String): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) {
                throw IOException("$label exceeds max size ($maxBytes bytes)")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun scrubToken(text: String, token: String): String {
        if (token.isEmpty()) return text
        return text.replace(token, "[redacted]")
    }

    fun hostOnly(url: String): String = try {
        URI(url).host?.takeIf { it.isNotBlank() } ?: "unknown host"
    } catch (_: Exception) {
        "unknown host"
    }

    fun safeNetworkMessage(e: Throwable, url: String, token: String = ""): String {
        val raw = e.message.orEmpty()
        val scrubbed = scrubToken(raw, token)
        return if (scrubbed.contains(url) || scrubbed.contains("/bot")) {
            "Network error contacting ${hostOnly(url)}"
        } else {
            scrubbed.ifBlank { "Network error contacting ${hostOnly(url)}" }
        }
    }

    fun isImageMimeOrName(contentType: String?, fileName: String): Boolean {
        val ct = contentType?.trim()?.lowercase()?.substringBefore(';').orEmpty()
        if (ct.startsWith("image/")) return true
        val ext = fileName.trim().lowercase().substringAfterLast('.', "")
        return ext in IMAGE_EXTENSIONS
    }

    fun imageContentType(fileName: String): String = when (fileName.trim().lowercase().substringAfterLast('.', "")) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "image/jpeg"
    }

    private const val OWN_CLOSE_MS = 2_000L
    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif")
}

/** Null also when the field is there but is no object, such as an explicit null. */
internal fun JsonObject.objectOrNull(name: String): JsonObject? = get(name) as? JsonObject
