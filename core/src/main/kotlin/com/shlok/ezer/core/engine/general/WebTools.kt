package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.safety.verify.EvidenceLedger
import com.shlok.ezer.core.engine.model.wholeEnd
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.Trust
import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.search.WebFetch
import com.shlok.ezer.core.search.WebFetchResult
import com.shlok.ezer.core.search.WebSearch
import com.shlok.ezer.core.search.WebSearchResult
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** The browser can do both of these too, so a failure says how to go on with it. */
private fun insteadBrowser(code: String, message: String, how: String, retryAfter: Long?) = ToolExecution(buildJsonObject {
    put("ok", false); put("error", code); put("message", message); put("fallback", how)
    retryAfter?.let { put("retryAfterSeconds", it) }
})

/** How many things one call looks up at the same time, and with that how many more there may be next to the first. */
private const val AT_ONCE = 5
private const val MORE = "more"

/** [first] and what is asked for next to it, each once. */
private fun ToolArgs.wanted(first: String, max: Int): List<String> = (listOf(first) + texts(MORE, 0..AT_ONCE - 1, max).orEmpty()).distinct()

private val ToolExecution.worked get() = content["ok"] != JsonPrimitive(false)

/**
 * Asks for all of [items] at the same time. The answers keep their order, and one that fails costs only its own. When none worked, the first failure is
 * the answer of the whole call.
 */
private suspend fun together(key: String, items: List<String>, list: String, ask: suspend (String) -> ToolExecution): ToolExecution {
    suspend fun one(item: String) = try {
        ask(item)
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        broken(e)
    } catch (e: Exception) {
        broken(e)
    }
    val all = coroutineScope { items.map { async { one(it) } }.awaitAll() }
    if (all.none { it.worked }) return all.first()
    return answer {
        putJsonArray(list) { items.zip(all).forEach { (item, one) -> add(JsonObject(mapOf(key to JsonPrimitive(item)) + one.content)) } }
    }.observing(*all.flatMap { it.observations }.toTypedArray())
}

private fun broken(e: Exception) = ToolExecution(buildJsonObject { put("ok", false); put("error", "operation_failed"); put("message", e.message ?: e::class.simpleName) })

internal class WebSearchTool(private val service: WebSearch) : GeneralTool("web_search", Verb.WebSearch, Risk.Read, Leaves.Nothing, "Search the web", offScreen = true) {
    override val sheet = sheet(
        "query" to textField("Words to search for, 1-500 characters."),
        "count" to wholeField("Optional result count, 1-10 (default 5).", 1, WebSearch.MAX_COUNT),
        MORE to textsField("Optional: up to ${AT_ONCE - 1} other searches that do not depend on this one. All run at the same time.", max = AT_ONCE - 1), required = listOf("query"),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val query = args.text("query", max = MOST)!!.trim()
        val count = args.whole("count", 1, WebSearch.MAX_COUNT) ?: 5
        val wanted = args.wanted(query, MOST)
        return if (wanted.size == 1) search(query, count) else together("query", wanted, "searches") { search(it, count) }
    }

    private suspend fun search(query: String, count: Int): ToolExecution = when (val found = service.search(query, count)) {
        is WebSearchResult.Failure -> insteadBrowser(found.code, found.message, "Use the browser tools to perform this search instead.", found.retryAfterSeconds)
        is WebSearchResult.Success -> if (found.hits.isEmpty()) answer {
            putJsonArray("results") {}
            put("hint", "No results. Try a different query or use the browser tools to search.")
        }.observing(Observation(ObsKind.Read, "No web search results for: $query", source = name))
        else answer {
            putJsonArray("results") {
                found.hits.forEach { hit -> addJsonObject {
                    put("title", Untrusted.wrap(hit.title)); put("url", Untrusted.wrap(hit.url)); put("snippet", Untrusted.wrap(hit.snippet))
                } }
            }
        }.observing(*found.hits.filter { it.title.isNotBlank() || it.snippet.isNotBlank() }.map { hit ->
            Observation(ObsKind.Read, listOf(hit.title, hit.snippet).filter { it.isNotBlank() }.joinToString("\n"), name, Place.page(hit.url), hit.title, trust = Trust.Untrusted)
        }.toTypedArray())
    }

    private companion object { const val MOST = 500 }
}

internal class WebFetchTool(private val service: WebFetch) : GeneralTool("web_fetch", Verb.WebFetch, Risk.Read, Leaves.Nothing, "Read web page", offScreen = true) {
    override val sheet = sheet(
        "url" to textField("The page address, starting with http:// or https://."),
        "offset" to wholeField("Character to start from, to read on through a long page (default 0).", 0, Int.MAX_VALUE),
        "maxChars" to wholeField("Characters to return, 1-$MOST (default $USUAL).", 1, MOST),
        MORE to textsField("Optional: up to ${AT_ONCE - 1} other page addresses. All are read at the same time, each from its start, and share the $MOST characters.", max = AT_ONCE - 1), required = listOf("url"),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val given = args.text("url", max = LONGEST)!!
        val asked = args.whole("offset", 0, Int.MAX_VALUE) ?: 0
        val most = args.whole("maxChars", 1, MOST) ?: USUAL
        val wanted = args.wanted(given.trim(), LONGEST)
        if (wanted.size == 1) return page(given, asked, most)
        return together("asked", wanted, "pages") { page(it, if (it == wanted.first()) asked else 0, minOf(most, MOST / wanted.size)) }
    }

    private suspend fun page(given: String, asked: Int, most: Int): ToolExecution {
        val url = WebFetch.parseUrl(given)?.toString() ?: return insteadBrowser("invalid_url", "Enter an HTTP or HTTPS address.", BROWSER, null)
        val page = when (val got = service.fetch(url)) {
            is WebFetchResult.Failure -> return insteadBrowser(got.code, got.message, BROWSER, got.retryAfterSeconds)
            is WebFetchResult.Success -> got.page
        }
        val text = page.text
        var from = asked.coerceAtMost(text.length)
        if (from in 1 until text.length && text[from].isLowSurrogate() && text[from - 1].isHighSurrogate()) from--
        val to = text.wholeEnd(from, most).let { if (it > from || from == text.length) it else from + Character.charCount(text.codePointAt(from)) }
        val part = text.substring(from, to)
        return answer {
            put("url", page.url)
            if (page.finalUrl != page.url) put("finalUrl", page.finalUrl)
            if (page.title.isNotBlank()) put("title", Untrusted.wrap(page.title))
            put("text", Untrusted.wrap(part))
            put("chars", text.length)
            if (from > 0) put("offset", from)
            if (to < text.length) {
                put("truncated", true)
                put("nextOffset", to)
                put("hint", "Characters $from-$to of ${text.length} are returned; pass offset=$to to read on.")
            }
            if (page.cut) { put("pageCut", true); put("pageCutHint", CUT) }
            if (from == 0 && page.links.isNotEmpty()) put("links", Untrusted.wrap(page.links.take(LINKS).joinToString("\n")))
        }.observing(Observation(ObsKind.Read, listOf(page.title, part).filter { it.isNotBlank() }.joinToString("\n").takeWhole(EvidenceLedger.READ_CHARS), name, Place.page(page.finalUrl),
            page.title.takeIf { it.isNotBlank() }, trust = Trust.Untrusted))
    }

    private companion object {
        const val LONGEST = 4000
        const val MOST = 30_000
        const val USUAL = 12_000
        const val LINKS = 30

        const val BROWSER = "Read this page with the built-in browser instead: web_read_page with this url, or web_navigate when it needs interaction."
        const val CUT = "The page is larger than the direct fetch limit, so this text is only its beginning; read the rest with the built-in browser (web_read_page)."
    }
}
