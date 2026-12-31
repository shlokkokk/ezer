package com.shlok.ezer.core.search

import com.shlok.ezer.core.net.LocalHosts
import com.shlok.ezer.core.net.NetProxy
import com.shlok.ezer.core.net.awaitBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.io.IOException
import java.net.Proxy

class DirectFetch(
    private val client: OkHttpClient = NetProxy.shared.client(),
    private val timeoutSec: Int = TIMEOUT_SEC,
) : WebFetch {
    override suspend fun fetch(url: String): WebFetchResult {
        val target = WebFetch.parseUrl(url)
            ?: return WebFetchResult.Failure("invalid_url", "Enter an HTTP or HTTPS address.")
        val request = Request.Builder().url(target)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.5")
            .get().build()
        return try {
            val call = client.newBuilder().addNetworkInterceptor(LocalRedirectGuard()).build().newCall(request)
            // The call's own limit ends the network part only, some pages take minutes to parse.
            withContext(Dispatchers.IO) {
                withTimeoutOrNull(timeoutSec * 1000L) { call.awaitBody(timeoutSec) { read(target.toString(), it) } }
            } ?: WebFetchResult.Failure("unreachable", "The page took too long to load and read.")
        } catch (e: LocalRedirect) {
            WebFetchResult.Failure("local_redirect", "The page redirects to an address on the local network. Such redirects are not followed.")
        } catch (e: IOException) {
            WebFetchResult.Failure("unreachable", "The page could not be reached (${e.javaClass.simpleName}).")
        } catch (e: StackOverflowError) {
            WebFetchResult.Failure("no_text", "The page is nested too deeply to be read.")
        }
    }

    private class LocalRedirect : IOException("redirect to a local address")

    /** A public page must not send the reader to the local network. If the first address is local itself, its redirects are followed. */
    private class LocalRedirectGuard : Interceptor {
        @Volatile private var fromLocal: Boolean? = null

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            // The name may be public and its address local. Behind a proxy the address is the proxy's.
            val route = chain.connection()?.route()?.takeIf { it.proxy.type() == Proxy.Type.DIRECT }
            val local = LocalHosts.reachesLocal(request.url.host) || route?.socketAddress?.address?.let(LocalHosts::isLocalAddress) == true
            val allowed = fromLocal ?: local.also { fromLocal = it }
            if (local && !allowed) throw LocalRedirect()
            val response = chain.proceed(request)
            // Checked here as well, so that a plainly local target is not even connected to.
            val next = if (response.isRedirect) response.header("Location")?.let(request.url::resolve) else null
            if (!allowed && next != null && LocalHosts.reachesLocal(next.host)) {
                response.close()
                throw LocalRedirect()
            }
            return response
        }
    }

    private fun read(requested: String, response: Response): WebFetchResult {
        val final = response.request.url.toString()
        if (!response.isSuccessful) {
            return WebFetchResult.Failure("http_error", "The page returned HTTP ${response.code}.")
        }
        val body = response.body ?: return WebFetchResult.Failure("no_text", "The page returned no content.")
        val type = body.contentType()
        val mime = type?.let { "${it.type}/${it.subtype}".lowercase() }
        val source = body.source()
        val cut = source.request(MAX_BYTES + 1)
        val bytes = source.buffer.readByteArray(minOf(source.buffer.size, MAX_BYTES))
        return when {
            mime == null || mime == "text/html" || mime == "application/xhtml+xml" -> {
                val doc = Jsoup.parse(bytes.inputStream(), type?.charset()?.name(), final)
                val signs = ScriptSigns(doc.select("noscript").isNotEmpty(), doc.select("script").sumOf { it.data().length })
                val page = HtmlReader.read(doc)
                if (needsScripts(page.text, signs)) {
                    WebFetchResult.Failure(
                        "no_text",
                        "Only ${page.text.length} characters of text came back without running the page's scripts; " +
                            "the page probably needs JavaScript, a sign-in, or blocks plain fetches.",
                    )
                } else {
                    WebFetchResult.Success(WebPage(requested, final, page.title, page.text, page.links, cut))
                }
            }
            mime.startsWith("text/") || mime.endsWith("/json") || mime.endsWith("+json") || mime.endsWith("/xml") || mime.endsWith("+xml") -> {
                val text = String(bytes, type.charset() ?: Charsets.UTF_8).trim()
                if (text.isEmpty()) WebFetchResult.Failure("no_text", "The page returned no text.")
                else WebFetchResult.Success(WebPage(requested, final, "", text, cut = cut))
            }
            else -> WebFetchResult.Failure("unsupported_content", "The address returned $mime, not a readable page.")
        }
    }

    internal data class ScriptSigns(val noscript: Boolean, val inlineScriptChars: Int)

    companion object {
        
        internal fun needsScripts(text: String, signs: ScriptSigns): Boolean =
            text.isEmpty() || (text.length < MIN_HTML_CHARS && (signs.noscript || signs.inlineScriptChars > text.length))

        
        private const val MAX_BYTES = 3L * 1024 * 1024
        
        const val MIN_HTML_CHARS = 200
        private const val TIMEOUT_SEC = 30
        
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
