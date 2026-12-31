package com.shlok.ezer.core.general

import com.shlok.ezer.core.model.wholeEnd
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.Trust
import com.shlok.ezer.core.screen.observation.Untrusted
import com.shlok.ezer.core.search.WebFetch
import com.shlok.ezer.core.search.WebFetchResult
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Concurrency
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object WebFetchTool : AgentTool {
    
    const val MAX_CHARS = 30_000
    private const val DEFAULT_CHARS = 12_000
    private const val MAX_LINKS = 30

    override val verb = Verb.WebFetch
    override val label = "Read web page"
    override val risk = Risk.Read
    override val offScreen = true
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef(
        "web_fetch", Prompts.tool("web_fetch", "maxChars" to MAX_CHARS),
        mapOf(
            "url" to str("The page address, starting with http:// or https://."),
            "offset" to int("Character to start from, to read on through a long page (default 0).", 0, Int.MAX_VALUE),
            "maxChars" to int("Characters to return, 1-$MAX_CHARS (default $DEFAULT_CHARS).", 1, MAX_CHARS),
        ),
        listOf("url"),
    )

    override fun available(ctx: ToolContext) = ctx.config.webFetch != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val raw = a.str("url", max = 4000)!!
        val target = WebFetch.parseUrl(raw) ?: return failure("invalid_url", "Enter an HTTP or HTTPS address.")
        val max = a.int("maxChars", 1, MAX_CHARS) ?: DEFAULT_CHARS
        val offset = a.int("offset", 0, Int.MAX_VALUE) ?: 0
        return when (val result = checkNotNull(ctx.config.webFetch).fetch(target.toString())) {
            is WebFetchResult.Success -> {
                val page = result.page
                val text = page.text
                val from = offset.coerceAtMost(text.length)
                val end = text.wholeEnd(from, max)
                val cut = text.substring(from, end)
                val place = page.finalUrl.ifBlank { page.url }
                ToolExecution(
                    buildJsonObject {
                        put("ok", true)
                        put("url", page.url)
                        if (page.finalUrl.isNotBlank() && page.finalUrl != page.url) put("finalUrl", page.finalUrl)
                        if (page.title.isNotBlank()) put("title", Untrusted.wrap(page.title))
                        put("text", Untrusted.wrap(cut))
                        put("chars", text.length)
                        if (from > 0) put("offset", from)
                        if (end < text.length) {
                            put("truncated", true)
                            put("nextOffset", end)
                            put("hint", "Characters $from-$end of ${text.length} are returned; pass offset=$end to read on.")
                        }
                        if (page.cut) {
                            put("pageCut", true)
                            put("pageCutHint", "The page is larger than the direct fetch limit, so this text is only its beginning; read the rest with the built-in browser (web_read_page).")
                        }
                        if (from == 0 && page.links.isNotEmpty()) {
                            put("links", Untrusted.wrap(page.links.take(MAX_LINKS).joinToString("\n")))
                        }
                    },
                    observations = listOf(
                        Observation(
                            ObsKind.Read, listOf(page.title, cut).filter(String::isNotBlank).joinToString("\n"), source = "web_fetch",
                            place = Place.page(place), title = page.title, trust = Trust.Untrusted,
                        ),
                    ),
                )
            }
            is WebFetchResult.Failure -> failure(result.code, result.message, result.retryAfterSeconds)
        }
    }

    private fun failure(code: String, message: String, retryAfterSeconds: Long? = null) = ToolExecution(buildJsonObject {
        put("ok", false)
        put("error", code)
        put("message", message)
        put("fallback", "Read this page with the built-in browser instead: web_read_page with this url, or web_navigate when it needs interaction.")
        retryAfterSeconds?.let { put("retryAfterSeconds", it) }
    })
}
