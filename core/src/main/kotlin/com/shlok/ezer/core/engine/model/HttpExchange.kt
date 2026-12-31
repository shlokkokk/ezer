package com.shlok.ezer.core.engine.model

import kotlinx.coroutines.CancellationException
import com.shlok.ezer.core.engine.net.NetProxy
import com.shlok.ezer.core.engine.net.awaitBody
import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.engine.net.newCallSentOnce
import com.shlok.ezer.core.model.ModelError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import java.io.IOException

/**
 * One request that is never repeated by itself, with a largest time for all of it. A lost line is a [ModelError]. Whatever [read] throws
 * reaches the caller as it is.
 */
internal suspend fun <T> OkHttpClient.exchange(request: Request, timeoutSec: Int, read: (Response) -> T): T {
    fun lost(e: IOException): ModelError = NetProxy.failure(this, request.url, e)?.let { ModelError.Proxy(it, e) } ?: ModelError.Network(e)
    val call = newCallSentOnce(request)
    return try {
        call.awaitBody(timeoutSec) { response -> runCatching { try { read(response) } catch (e: IOException) { throw lost(e) } } }
    } catch (e: IOException) {
        // OkHttp wraps what an interceptor throws. A stop has to stay a stop.
        generateSequence<Throwable>(e) { it.cause }.take(3).flatMap { it.suppressed.asSequence() }.filterIsInstance<CancellationException>().firstOrNull()?.let { throw it }
        throw lost(e)
    }.getOrThrow()
}

/** The body is larger than it may be. [bytes] is what is known of its size. */
internal class TooManyBytes(val bytes: Long) : Exception("The answer is too large")

/** The whole body, or [TooManyBytes] as soon as it is clear that it is larger. */
internal fun Response.readUpTo(max: Long): ByteArray {
    val body = body!!
    if (body.contentLength() > max) throw TooManyBytes(body.contentLength())
    val all = Buffer()
    val source = body.source()
    while (source.read(all, CHUNK) >= 0) if (all.size > max) throw TooManyBytes(all.size)
    return all.readByteArray()
}

/** Null when the body is no JSON object or too large. */
internal fun Response.rootUpTo(max: Long): JsonObject? {
    val text = try { readUpTo(max).decodeToString() } catch (e: TooManyBytes) { return null }
    return Json.jsonObjectOrNull(text.removePrefix("\uFEFF"))
}

private const val CHUNK = 64 * 1024L
