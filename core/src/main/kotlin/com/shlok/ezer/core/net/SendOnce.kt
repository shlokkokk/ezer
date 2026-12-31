package com.shlok.ezer.core.net

import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.ResponseBody
import okio.BufferedSink
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * A client for requests that change something. OkHttp repeats a POST on its own when the connection drops before the
 * answer, although the server may have acted on it. A one-shot body forbids that and still allows another address
 * while no connection exists. When the server or a proxy answers that it did not act on the request, because it belongs to another
 * address or a password is missing, it may go out again. Idle connections are not reused: the server may have closed one unnoticed, and without
 * the repeat such a request would fail for no reason.
 */
internal fun OkHttpClient.sendingOnce(): OkHttpClient = newBuilder()
    .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
    .addInterceptor { chain ->
        val request = chain.request()
        val body = request.body ?: return@addInterceptor chain.proceed(request)
        chain.proceed(request.newBuilder().method(request.method, OneShotBody(body)).build())
    }
    .addNetworkInterceptor { chain ->
        chain.proceed(chain.request()).also { (chain.request().body as? OneShotBody)?.refused = it.code in NOT_ACTED_ON }
    }
    .build()

/** The two redirects that keep the method, and a proxy that wants its password. */
private val NOT_ACTED_ON = setOf(307, 308, 407)

private class OneShotBody(private val body: RequestBody) : RequestBody() {
    @Volatile var refused = false

    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun writeTo(sink: BufferedSink) {
        refused = false
        body.writeTo(sink)
    }
    override fun isOneShot() = !refused
}

/** Whether no connection to the server was made, so that the request surely did not reach it. */
internal fun neverSent(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(6).any {
    it is UnknownHostException || it is ConnectException || it is NoRouteToHostException ||
        it is SSLHandshakeException || it is SSLPeerUnverifiedException ||
        (it is SocketTimeoutException && it.message.orEmpty().contains("connect", ignoreCase = true))
}

/** The body as text, or an error instead of reading more than [maxBytes] into memory. */
internal fun ResponseBody.stringUpTo(maxBytes: Long): String {
    if (source().request(maxBytes + 1)) throw IOException("The answer is larger than ${maxBytes / (1024 * 1024)} MiB")
    return string()
}
