package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Concurrency
import com.shlok.ezer.core.tool.Entry
import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.bool
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.failCode
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.num
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal object ReadPageTool : WebTool(
    "web_read_page", Verb.ReadPage, Risk.Read, "Read web page",
    linkedMapOf(
        "url" to str("Read this http(s) address in a temporary background tab instead of the current tab; the current tab is not touched."),
        "maxChars" to int("Characters to return, 1-$READ_PAGE_MAX_CHARS (default $READ_PAGE_DEFAULT_CHARS).", 1, READ_PAGE_MAX_CHARS),
        "offset" to int("Where to start, from nextOffset of the previous call (default 0).", 0, Int.MAX_VALUE),
        "unfold" to bool("Give collapsed blocks (navigation, footer, link lists) in full (default false). offset/nextOffset count in the same mode, so keep it the same while paging."),
    ),
) {
    override val entry get() = Entry.Alone

    override suspend fun work(a: Args, port: WebPort, ctx: ToolContext): ToolExecution {
        val max = a.int("maxChars", 1, READ_PAGE_MAX_CHARS) ?: READ_PAGE_DEFAULT_CHARS
        val offset = a.int("offset", 0, Int.MAX_VALUE) ?: 0
        val unfold = a.bool("unfold", false)
        val url = a.str("url", max = 4000)?.trim()
        url?.let { problem(it) }?.let { throw ArgError("url", it) }
        val page = try { port.read(PageRead(max, offset, unfold, url)) } catch (_: UnsupportedOperationException) { return failCode("background_read_unavailable") }
        page.netError?.let { return fail("page_not_loaded", Feedback.format("read_url_not_loaded", "url" to (url ?: page.url), "error" to it)) }
        val part = PageRead(max).segment(page.text)
        return ok {
            put("url", page.url); put("title", page.title)
            if (url != null) put("background", true)
            put("unfold", unfold)
            page.quality?.let { howWell(it, background = url != null) }
            put("text", Untrusted.wrap(part.text))
            putJsonArray("links") { page.links.take(MAX_LINKS).forEach { (text, to) -> addJsonObject { put("text", text); put("url", to) } } }
            putJsonArray("images") { page.images.take(MAX_IMAGES).forEach { (alt, from) -> addJsonObject { put("alt", alt); put("url", from) } } }
            put("truncated", page.truncated || part.truncated)
            put("nextOffset", JsonPrimitive(page.nextOffset))
        }
    }

    private fun problem(url: String): String? = if (WebUrlPolicy.external(url) != null) "is an app link, not a web page" else WebUrlPolicy.checkNavigable(url)

    private fun JsonObjectBuilder.howWell(q: ReadQuality, background: Boolean) {
        put("verdict", q.verdict.wire)
        q.cause?.let { put("verdictCause", it) }
        put("chars", q.chars); put("textDensity", q.textDensity)
        q.published?.let { put("published", it) }
        q.updated?.let { put("updated", it) }
        if (q.dialogs > 0) put("openDialogs", q.dialogs)
        if (q.folded > 0) put("folded", q.folded)
        if (background && q.verdict == ReadVerdict.THIN) put("hint", Feedback["read_url_thin"])
    }

    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (!r.worked) return emptyList()
        val c = r.content
        val from = o.whole("offset") ?: 0
        val url = c.text("url").orEmpty()
        fun lines(name: String, kind: String, words: String) = c.list(name).filterIsInstance<JsonObject>().map { "$kind \"${it.text(words).orEmpty()}\" ${it.text("url").orEmpty()}" }
        val text = listOfNotNull(
            "Page text ($url, from char $from)",
            c.text("text")?.let(::unwrapped)?.takeIf { it.isNotBlank() },
            lines("links", "Link", "text").takeIf { it.isNotEmpty() }?.joinToString("\n"),
            lines("images", "Image", "alt").takeIf { it.isNotEmpty() }?.joinToString("\n"),
        ).joinToString("\n")
        val read = if (c.text("text").isNullOrEmpty() && c.list("links").isEmpty() && c.list("images").isEmpty()) emptyList() else fromPage(ObsKind.Read, text, Place.page(url), c.text("title")?.takeIf { it.isNotBlank() })
        return read + openedPage(name, r)
    }

    private const val MAX_LINKS = 50
    private const val MAX_IMAGES = 20
}

/** The text inside the frame that marks it as not to be trusted. */
internal fun unwrapped(text: String): String =
    text.removePrefix(Untrusted.OPEN + "\n").removeSuffix("\n" + Untrusted.CLOSE).replace("<\\/untrusted>", Untrusted.CLOSE)

internal object DownloadsTool : WebTool("web_downloads", Verb.Downloads, Risk.Read, "Check downloads") {
    override val concurrency get() = Concurrency.ParallelSafe

    override suspend fun work(a: Args, port: WebPort, ctx: ToolContext): ToolExecution {
        val all = try { port.downloads() } catch (_: UnsupportedOperationException) { return failCode("downloads_unavailable") }
        return ok {
            putJsonArray("downloads") {
                all.forEach { d -> addJsonObject {
                    put("file", d.file); put("bytes", d.bytes)
                    d.mime?.let { put("mime", it) }
                    put("status", d.status)
                    d.error?.let { put("error", it) }
                } }
            }
            if (all.isNotEmpty()) put("note", Feedback["download_names_untrusted"])
        }
    }

    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        val lines = r.content.list("downloads").filterIsInstance<JsonObject>().map { d -> listOfNotNull("file=${d.text("file")}", "status=${d.text("status")}", "bytes=${d.text("bytes")}", d.text("error")?.let { "error=$it" }).joinToString(" ") }
        return if (lines.isEmpty()) emptyList() else fromPage(ObsKind.Read, lines.joinToString("\n", "Downloads (file names come from the page):\n"), null)
    }
}

private const val CUT = "\n…[truncated: "

internal object CaptureTool : WebTool(
    "web_capture", Verb.Capture, Risk.Read, "Check page network data",
    linkedMapOf(
        "id" to str("id from a previous list, to get that response with its body."), "urlContains" to str("Only responses whose url contains this text."),
        "method" to str("Only this HTTP method, e.g. GET or POST."), "sinceLastAction" to bool("Only requests sent since the last tap/type/navigate on the page (default false)."),
        "maxChars" to int("Body characters to return, 1-$CAPTURE_BODY_MAX_CHARS (default $CAPTURE_BODY_DEFAULT_CHARS).", 1, CAPTURE_BODY_MAX_CHARS),
    ), words = listOf("list_max" to CAPTURE_LIST_MAX),
) {
    override suspend fun work(a: Args, port: WebPort, ctx: ToolContext): ToolExecution {
        val id = a.str("id", max = 200)
        val part = a.str("urlContains", max = 500)
        val method = a.str("method", max = 20)
        val since = a.bool("sinceLastAction", false)
        val max = a.int("maxChars", 1, CAPTURE_BODY_MAX_CHARS) ?: CAPTURE_BODY_DEFAULT_CHARS
        if (id != null) {
            val one = port.capture(id) ?: return fail("capture_not_found", Feedback.format("capture_not_found", "id" to id))
            return ok { about(one); body(one, max) }
        }
        val all = port.captures(part, method, since)
        return ok {
            putJsonArray("responses") { all.takeLast(CAPTURE_LIST_MAX).forEach { addJsonObject { about(it) } } }
            put("total", all.size)
            if (all.isNotEmpty()) put("note", Feedback["capture_untrusted"])
        }
    }

    private fun JsonObjectBuilder.about(c: CapturedResponse) {
        put("id", c.id); put("url", Redactor.network(url = c.url).url); put("method", c.method); put("type", c.type); put("state", c.state.wire)
        c.status?.let { put("status", it) }
        c.mime?.let { put("mime", it) }
        c.size?.let { put("size", it) }
        if (c.fromCache) put("fromCache", true)
        c.error?.let { put("error", it) }
    }

    private fun JsonObjectBuilder.body(c: CapturedResponse, max: Int) {
        val clean = c.body?.let { Redactor.network(body = it).body.orEmpty() } ?: return put("bodyNote", c.bodyNote ?: "unavailable").let {}
        val shown = clean.takeWhole(max)
        put("body", Untrusted.wrap(if (shown.length < clean.length) "$shown$CUT${clean.length - shown.length} more characters]" else shown))
        put("truncated", shown.length < clean.length || c.bodyTruncated)
        WebBarrier.apiRisk(clean)?.let { put("riskControl", it); put("hint", Feedback["capture.risk_control"]) }
    }

    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        val body = r.content.text("body")?.takeIf { r.worked } ?: return emptyList()
        val url = r.content.text("url").orEmpty()
        return fromPage(ObsKind.Read, "Network response ($url, HTTP ${r.content.whole("status")})\n${unwrapped(body).substringBefore(CUT)}", Place.page(url))
    }
}

internal object WaitForTool : WebTool(
    "web_wait_for", Verb.WaitFor, Risk.Read, "Wait for page change",
    linkedMapOf(
        "condition" to str("What to wait for.", WaitKind.entries.map { it.wire }.sortedBy(listOf("text_present", "text_absent", "url_contains", "network_idle")::indexOf)),
        "value" to str("The text or url fragment; required except for network_idle."), "seconds" to JsonObject(num("0.5-$WAIT_MAX_SECONDS seconds (default 5).", 0.5) + ("maximum" to JsonPrimitive(WAIT_MAX_SECONDS))),
    ), listOf("condition"), listOf("max_seconds" to WAIT_MAX_SECONDS),
) {
    override val yieldsToSteer get() = true

    override suspend fun work(a: Args, port: WebPort, ctx: ToolContext): ToolExecution {
        val kind = WaitKind.of(a.str("condition")!!) ?: throw ArgError("condition", "must be one of ${WaitKind.entries.joinToString("|") { it.wire }}")
        val value = a.str("value", max = 500)
        if (value == null && kind != WaitKind.NETWORK_IDLE) throw ArgError("value", "required for ${kind.wire}")
        val seconds = a.number("seconds") ?: DEFAULT_SECONDS
        if (seconds < 0.5 || seconds > WAIT_MAX_SECONDS) throw ArgError("seconds", "must be between 0.5 and $WAIT_MAX_SECONDS")
        val r = port.waitFor(kind, value, (seconds * 1000).toLong())
        return ok {
            put("condition", kind.wire); put("met", r.met); put("waitedMs", r.waitedMs)
            r.url?.let { put("url", Redactor.network(url = it).url) }
            if (!r.met) put("hint", Feedback.format("wait_not_met", "seconds" to if (seconds % 1.0 == 0.0) "${seconds.toInt()}" else "$seconds"))
        }
    }

    private const val DEFAULT_SECONDS = 5.0
}
