package com.shlok.ezer.core.engine.search

import com.shlok.ezer.core.engine.net.LocalHosts
import com.shlok.ezer.core.search.WebFetch
import com.shlok.ezer.core.search.WebFetchResult
import com.shlok.ezer.core.search.WebPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException

/** Reads a page from its own server. [timeoutSec] covers everything, also the work on the text. */
class DirectFetch(private val client: OkHttpClient, private val timeoutSec: Int = 30) : WebFetch {
    private val pages = PageRedirects(client, PageContent.HEADERS)

    override suspend fun fetch(url: String): WebFetchResult {
        val asked = WebAddresses.page(url) ?: return invalidUrl()
        return try {
            withContext(Dispatchers.Default) {
                withTimeoutOrNull(timeoutSec * 1_000L) { pages.get(asked) { last, answer, stopped -> read(asked, last, answer, stopped) } }
            } ?: unreachable("no complete answer within $timeoutSec seconds")
        } catch (e: CancellationException) {
            throw e
        } catch (e: LocalRedirect) {
            WebFetchResult.Failure("local_redirect", "The page redirects to an address on this phone or its local network. This is not opened.")
        } catch (e: IOException) {
            Trouble.proxyFault(client, asked, e)?.let { WebFetchResult.Failure("unreachable", it) } ?: unreachable(e.javaClass.simpleName)
        } catch (e: Exception) {
            unreachable(e.javaClass.simpleName)
        } catch (e: StackOverflowError) {
            WebFetchResult.Failure("no_text", "The page is nested too deeply to read it.")
        }
    }

    private fun read(asked: HttpUrl, last: HttpUrl, answer: Response, stopped: () -> Boolean): WebFetchResult {
        if (answer.code == 407) return Trouble.ofStatus(407, null).let { WebFetchResult.Failure("unreachable", it.message) }
        if (!answer.isSuccessful) {
            return WebFetchResult.Failure("http_error", "The page answered with HTTP ${answer.code}.", answer.headers.retryAfterSeconds())
        }
        val content = PageContent.read(answer, last, stopped)
            ?: return WebFetchResult.Failure("unsupported_content", "This is not a text page (${answer.body?.contentType()?.let { "${it.type}/${it.subtype}" }}).")
        if (content.text.isEmpty()) return noText()
        return WebFetchResult.Success(WebPage("$asked", "$last", content.title, content.text, content.links, content.cut))
    }

    private fun unreachable(why: String) = WebFetchResult.Failure("unreachable", "The page cannot be reached ($why).")
}

/** Lets Ollama read the page. */
class OllamaFetch(
    private val apiKey: String,
    client: OkHttpClient,
    private val url: HttpUrl = URL.toHttpUrl(),
    timeoutSec: Int = 60,
) : WebFetch {
    private val service = JsonService(client, timeoutSec)

    override suspend fun fetch(url: String): WebFetchResult {
        val asked = WebAddresses.page(url) ?: return invalidUrl()
        if (LocalHosts.reachesLocal(asked.host)) return WebFetchResult.Failure("invalid_url", "Local addresses are not given to an online service.")
        return Trouble.caught(service.client, this.url, Trouble::ofPage) {
            val reply = service.send(JsonService.post(this.url, buildJsonObject { put("url", "$asked") }).bearer(apiKey).build())
            val answer = reply.json
            when {
                !reply.ok -> Trouble.ofStatus(reply.status, reply.headers.retryAfterSeconds()).ofPage()
                reply.body == null -> Trouble.tooLarge().ofPage()
                answer == null -> Trouble.badAnswer().ofPage()
                answer.text("content").isEmpty() -> noText()
                else -> WebFetchResult.Success(WebPage("$asked", "$asked", answer.text("title"), answer.text("content"), links(answer["links"] as? JsonArray)))
            }
        }
    }

    private fun links(list: JsonArray?): List<String> =
        list.orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(WebAddresses::source) }.distinct()

    companion object {
        const val URL = "https://ollama.com/api/web_fetch"
    }
}

/** Asks [service] first and reads the page itself when that fails. Local addresses are never given away. */
class FallbackFetch(private val service: WebFetch, private val direct: WebFetch) : WebFetch {
    override suspend fun fetch(url: String): WebFetchResult {
        val address = WebAddresses.page(url)
        if (address == null || LocalHosts.reachesLocal(address.host)) return direct.fetch(url)
        val page = try {
            service.fetch(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        return page as? WebFetchResult.Success ?: direct.fetch(url)
    }
}

private fun invalidUrl() = WebFetchResult.Failure("invalid_url", "Enter an HTTP or HTTPS address without a user name.")

private fun noText() = WebFetchResult.Failure("no_text", "The page has no readable text without running its scripts.")
