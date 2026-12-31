package com.shlok.ezer.core.engine.search

import com.shlok.ezer.core.search.WebSearch
import com.shlok.ezer.core.search.WebSearchHit
import com.shlok.ezer.core.search.WebSearchResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** What all services share. [read] gives null when the answer has the wrong shape. */
private class ServiceSearch(
    client: OkHttpClient,
    private val url: HttpUrl,
    timeoutSec: Int,
    private val ask: (query: String, count: Int) -> Request.Builder,
    private val special: (Reply) -> WebSearchResult? = { null },
    private val read: (JsonObject) -> List<WebSearchHit>?,
) : WebSearch {
    private val service = JsonService(client, timeoutSec)

    override suspend fun search(query: String, count: Int): WebSearchResult =
        Trouble.caught(service.client, url, Trouble::ofSearch) {
            val wanted = count.coerceIn(1, WebSearch.MAX_COUNT)
            val reply = service.send(ask(query, wanted).build())
            special(reply) ?: when {
                !reply.ok -> Trouble.ofStatus(reply.status, reply.headers.retryAfterSeconds()).ofSearch()
                reply.body == null -> Trouble.tooLarge().ofSearch()
                else -> reply.json?.let(read)?.let { WebSearchResult.Success(it.take(wanted)) } ?: Trouble.badAnswer().ofSearch()
            }
        }
}

/** Works without a key too, at another address. */
class YouSearch(
    apiKey: String? = null,
    client: OkHttpClient,
    keylessUrl: HttpUrl = KEYLESS_URL.toHttpUrl(),
    keyedUrl: HttpUrl = KEYED_URL.toHttpUrl(),
    timeoutSec: Int = SEARCH_SECONDS,
) : WebSearch by ServiceSearch(
    client, if (apiKey.isNullOrBlank()) keylessUrl else keyedUrl, timeoutSec,
    ask = { query, count ->
        if (apiKey.isNullOrBlank()) {
            JsonService.get(keylessUrl.newBuilder().addQueryParameter("query", query).addQueryParameter("count", "$count").build())
        } else {
            JsonService.post(keyedUrl, buildJsonObject { put("query", query); put("count", count) }).key("X-API-Key", apiKey)
        }
    },
    read = { answer ->
        (answer["results"] as? JsonObject)?.let { results ->
            if (results["web"].let { it == null || it is JsonNull }) emptyList()
            else results.hits("web") { it.text("description").ifEmpty { it.texts("snippets").firstOrNull().orEmpty() } }
        }
    },
) {
    companion object {
        const val KEYLESS_URL = "https://api.you.com/v1/agents/search"
        const val KEYED_URL = "https://ydc-index.io/v1/search"
    }
}

class JinaSearch(
    apiKey: String, client: OkHttpClient, url: HttpUrl = URL.toHttpUrl(), timeoutSec: Int = SEARCH_SECONDS,
) : WebSearch by ServiceSearch(
    client, url, timeoutSec,
    ask = { query, count ->
        JsonService.post(url, buildJsonObject { put("q", query); put("num", count) }).bearer(apiKey).header("X-Respond-With", "no-content")
    },
    special = { if (saysNothingFound(it)) WebSearchResult.Success(emptyList()) else null },
    read = { answer -> answer.hits("data") { it.firstText("description", "content") } },
) {
    companion object {
        const val URL = "https://s.jina.ai/"
    }
}

/** Jina reports an empty result as an error. */
private fun saysNothingFound(reply: Reply): Boolean {
    if (reply.status != 422) return false
    val answer = reply.json ?: return false
    return answer.text("status") == "42206" || answer.text("message").startsWith("No search results", ignoreCase = true)
}

class ExaSearch(
    apiKey: String, client: OkHttpClient, url: HttpUrl = URL.toHttpUrl(), timeoutSec: Int = SEARCH_SECONDS,
) : WebSearch by ServiceSearch(
    client, url, timeoutSec,
    ask = { query, count ->
        JsonService.post(url, buildJsonObject {
            put("query", query)
            put("numResults", count)
            putJsonObject("contents") { put("highlights", true) }
        }).bearer(apiKey)
    },
    read = { answer ->
        answer.hits("results") { it.texts("highlights").joinToString(" … ").ifEmpty { it.firstText("summary", "text") } }
    },
) {
    companion object {
        const val URL = "https://api.exa.ai/search"
    }
}

class DeepSeekSearch(
    apiKey: String, client: OkHttpClient, url: HttpUrl = URL.toHttpUrl(), timeoutSec: Int = SEARCH_SECONDS,
) : WebSearch by ServiceSearch(
    client, url, timeoutSec,
    ask = { query, count ->
        JsonService.post(url, buildJsonObject { put("query", query); put("count", count); put("need_content", false) }).bearer(apiKey)
    },
    read = { answer -> answer.hits("results") { it.firstText("snippet", "summary") } },
) {
    companion object {
        const val URL = "https://api.deepseek.com/v1/tools/search"
    }
}

class OllamaSearch(
    apiKey: String, client: OkHttpClient, url: HttpUrl = URL.toHttpUrl(), timeoutSec: Int = SEARCH_SECONDS,
) : WebSearch by ServiceSearch(
    client, url, timeoutSec,
    ask = { query, count -> JsonService.post(url, buildJsonObject { put("query", query); put("max_results", count) }).bearer(apiKey) },
    read = { answer -> answer.hits("results") { it.text("content") } },
) {
    companion object {
        const val URL = "https://ollama.com/api/web_search"
    }
}

/** The user's own server. */
class SearxngSearch(base: HttpUrl, client: OkHttpClient, timeoutSec: Int = SEARCH_SECONDS) : WebSearch by ServiceSearch(
    client, base, timeoutSec,
    ask = { query, _ ->
        JsonService.get(searchPage(base).newBuilder().addQueryParameter("q", query).addQueryParameter("format", "json").build())
    },
    special = {
        if (it.status != 403) null
        else Trouble("json_disabled", "This SearXNG server does not give JSON. Its settings need json under search.formats.").ofSearch()
    },
    read = { answer -> answer.hits("results") { it.text("content") } },
)

private fun searchPage(base: HttpUrl): HttpUrl =
    if (base.pathSegments.lastOrNull { it.isNotEmpty() } == "search") base
    else base.newBuilder().apply { if (base.pathSegments.last().isEmpty()) setPathSegment(base.pathSize - 1, "search") else addPathSegment("search") }.build()

/** The strings of a list that are not blank. */
private fun JsonObject.texts(key: String): List<String> =
    (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null } }

internal const val SEARCH_SECONDS = 60
