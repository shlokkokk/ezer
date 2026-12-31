package com.shlok.ezer.core.engine.search

import com.shlok.ezer.core.engine.net.KeyRedirects
import com.shlok.ezer.core.engine.net.LocalHosts
import com.shlok.ezer.core.engine.net.awaitBody
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy

/** A public page tried to lead into the phone or its network. */
internal class LocalRedirect : IOException("A public page leads to a local address")

/**
 * Reads one page and follows its redirects itself, so that every step is checked before anything connects.
 * A local address the user named is fine, also with its redirects. A public page never leads to one.
 */
internal class PageRedirects(client: OkHttpClient, private val headers: Headers) {
    private val client = KeyRedirects.addTo(client).newBuilder()
        .followRedirects(false).followSslRedirects(false).cookieJar(CookieJar.NO_COOKIES).cache(null).build()

    private sealed interface Step<out T>
    private class Next(val url: HttpUrl) : Step<Nothing>
    private class Done<T>(val value: T) : Step<T>

    /** [read] runs on a thread of the HTTP client. Its last argument tells when nobody waits any more. */
    suspend fun <T> get(start: HttpUrl, read: (HttpUrl, Response, () -> Boolean) -> T): T {
        var local = LocalHosts.reachesLocal(start.host)
        val first = client.newBuilder().addNetworkInterceptor { chain ->
            val route = chain.connection()!!.route()
            if (route.proxy.type() == Proxy.Type.DIRECT && !LocalHosts.isPublic(route.socketAddress.address)) local = true
            chain.proceed(chain.request())
        }.build()
        var url = start
        repeat(MAX_REDIRECTS + 1) { hop ->
            val http = when {
                hop == 0 -> first
                local -> client
                LocalHosts.reachesLocal(url.host) -> throw LocalRedirect()
                else -> client.newBuilder().dns(PublicOnly(client.dns, url.host)).build()
            }
            val call = http.newCall(Request.Builder().url(url).headers(headers).build())
            val here = url
            when (val step = call.awaitBody { answer -> next(here, answer)?.let(::Next) ?: Done(read(here, answer, call::isCanceled)) }) {
                is Next -> url = step.url
                is Done -> return step.value
            }
        }
        throw IOException("Too many redirects")
    }

    private fun next(from: HttpUrl, answer: Response): HttpUrl? {
        if (answer.code !in REDIRECTS) return null
        return answer.header("Location")?.let(from::resolve)?.newBuilder()?.username("")?.password("")?.build()
    }

    /** Equal for the same host, so that open connections can be used again. The name of a proxy is not the page's doing. */
    private data class PublicOnly(val inner: Dns, val host: String) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = inner.lookup(hostname)
            return if (hostname != host) all else all.filter(LocalHosts::isPublic).ifEmpty { throw LocalRedirect() }
        }
    }

    private companion object {
        const val MAX_REDIRECTS = 20
        val REDIRECTS = setOf(300, 301, 302, 303, 307, 308)
    }
}
