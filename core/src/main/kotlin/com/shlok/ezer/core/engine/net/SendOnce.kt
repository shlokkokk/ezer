package com.shlok.ezer.core.engine.net

import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import java.util.concurrent.TimeUnit

/**
 * A call for a request that changes something or costs money: a message, a purchase, a paid search. OkHttp would repeat it on
 * its own after a 408, a 503 or a cut line, although the server may have acted on it. Trying the next address of a server that
 * cannot be reached is still fine, and so is a repeat after a 307, 308 or 407, because then nothing was done yet.
 */
internal fun OkHttpClient.newCallSentOnce(request: Request): Call {
    val body = request.body ?: return newCall(request)
    val once = OnceBody(body)
    // An idle connection may be dead without anybody knowing, and then this request could not be repeated.
    val fresh = ConnectionPool(0, 1, TimeUnit.SECONDS)
    return newBuilder().connectionPool(fresh).addNetworkInterceptor { chain ->
        chain.proceed(chain.request()).also { once.lastStatus = it.code }
    }.build().newCall(request.newBuilder().method(request.method, once).build())
}

private class OnceBody(private val body: RequestBody) : RequestBody() {
    @Volatile var lastStatus = 0

    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun isDuplex() = body.isDuplex()
    override fun writeTo(sink: okio.BufferedSink) {
        lastStatus = 0
        body.writeTo(sink)
    }

    override fun isOneShot(): Boolean = body.isOneShot() || lastStatus !in NOT_DONE

    private companion object {
        val NOT_DONE = setOf(307, 308, 407)
    }
}
