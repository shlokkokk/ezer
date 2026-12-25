package com.shlok.ezer.core.net

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Keys go only to the service they are for. OkHttp drops `Authorization` when a redirect leaves the service, but not
 * `x-api-key` and the like. Users can add headers of any name to a provider, so only the plain ones here go along.
 */
internal object KeyRedirects : Interceptor {
    private val PLAIN = setOf(
        "host", "user-agent", "connection", "transfer-encoding", "content-type", "content-length", "content-encoding", "proxy-authorization",
        "accept", "accept-encoding", "accept-language", "accept-charset", "range", "if-range",
        "if-none-match", "if-modified-since", "if-match", "if-unmodified-since", "cache-control", "pragma",
    )

    /** A network interceptor: it sees every redirect, [Interceptor.Chain.call] still holds the first request. */
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (sameService(chain.call().request().url, request.url)) return chain.proceed(request)
        val plain = request.newBuilder()
        request.headers.names().filter { it.lowercase() !in PLAIN }.forEach(plain::removeHeader)
        return chain.proceed(plain.build())
    }

    fun sameService(first: HttpUrl, now: HttpUrl): Boolean = first.host == now.host &&
        ((first.scheme == now.scheme && first.port == now.port) || (first.port == 80 && now.isHttps && now.port == 443))
}
