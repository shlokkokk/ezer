package com.shlok.ezer.core.engine.net

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.net.Proxy

/** A redirect to another service gets plain headers only. Keys and the user's own headers stay with the host they are for. */
internal object KeyRedirects : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = withoutForeignLogin(chain)
        if (sameService(chain.call().request().url, request.url)) return chain.proceed(request)
        val plain = request.newBuilder()
        request.headers.names().filterNot { it.lowercase() in PLAIN }.forEach(plain::removeHeader)
        return chain.proceed(plain.build())
    }

    /** OkHttp keeps the proxy login in the request when a redirect leaves the proxy or goes on inside a tunnel. */
    private fun withoutForeignLogin(chain: Interceptor.Chain): Request {
        val request = chain.request()
        val proxyReadsIt = chain.connection()?.route()?.proxy?.type() == Proxy.Type.HTTP && !request.isHttps
        return if (proxyReadsIt || request.header(PROXY_LOGIN) == null) request else request.newBuilder().removeHeader(PROXY_LOGIN).build()
    }

    /** The same scheme, host and port, or the usual step from http to https on one host. */
    fun sameService(from: HttpUrl, to: HttpUrl): Boolean = from.host == to.host &&
        ((from.scheme == to.scheme && from.port == to.port) || (!from.isHttps && from.port == 80 && to.isHttps && to.port == 443))

    /** Adds the rule to a client from elsewhere. */
    fun addTo(client: OkHttpClient): OkHttpClient =
        if (this in client.networkInterceptors) client else client.newBuilder().addNetworkInterceptor(this).build()

    private const val PROXY_LOGIN = "Proxy-Authorization"
    private val PLAIN = setOf(
        "accept", "accept-encoding", "accept-language", "cache-control", "connection", "content-encoding", "content-length", "content-type",
        "host", "if-match", "if-modified-since", "if-none-match", "if-range", "if-unmodified-since", "pragma", "proxy-authorization",
        "range", "transfer-encoding", "upgrade-insecure-requests", "user-agent",
    )
}
