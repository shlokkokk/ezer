package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.uistate.PageDialog
import com.shlok.ezer.core.engine.screen.session.dialogJson
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Entry
import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.argStr
import com.shlok.ezer.core.tool.bool
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.failCode
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal object NavigateTool : WebTool(
    "web_navigate", Verb.Navigate, Risk.Write, "Open web page",
    linkedMapOf("url" to str("Full http:// or https:// address."), "newTab" to bool("Open in a new tab instead of the current one (default false).")), listOf("url"),
) {
    override val entry get() = Entry.Opens
    override val logged get() = true
    override val wideTarget get() = true

    override suspend fun work(a: Args, port: WebPort, ctx: ToolContext): ToolExecution {
        val url = a.str("url", max = 4000)!!.trim()
        val newTab = a.bool("newTab", false)
        WebUrlPolicy.external(url)?.let { return leadsToApp(it) }
        WebUrlPolicy.checkNavigable(url)?.let { throw ArgError("url", it) }
        val dwell = ctx.web!!.dwell
        dwell.before(url, port)
        val page = port.navigate(url, newTab)
        page.externalLink?.let { return leadsToApp(it) }
        page.netError?.let { return notOpened(it, page) }
        page.download?.let { return becameFile(it, page.tab.tabId) }
        ctx.forgetScreen()
        dwell.seen(page.tab.url)
        return ok {
            put("tabId", page.tab.tabId); put("url", page.tab.url); put("title", page.tab.title)
            page.httpStatus?.let { put("httpStatus", it) }
            put("loaded", page.loaded); put("newTab", page.newTab)
            if (page.settled == false) put("settled", false)
            page.upgradedFrom?.let { put("upgradedToHttps", true); put("requestedUrl", it) }
            page.dialog?.let { put("dialog", dialogJson(it)) }
            hint(page.dialog, page.loaded)?.let { put("hint", it) }
        }
    }

    private fun hint(dialog: PageDialog?, loaded: Boolean) = if (dialog != null) Feedback["page_dialog"] else if (!loaded) Feedback["page_loading"] else null

    private fun leadsToApp(link: ExternalLink) = fail("external_app_link", Feedback["external_app_link"]).let { r ->
        val about = buildJsonObject { put("url", link.url); link.packageName?.let { put("package", it) } }
        r.with(content = JsonObject(r.content.filterKeys { it == "ok" || it == "error" } + about + r.content))
    }

    private fun notOpened(code: String, page: NavResult): ToolExecution {
        val r = fail("navigation_failed", Feedback.format("navigation_failed", "code" to code))
        return r.with(content = JsonObject(r.content + buildJsonObject { put("netError", code); if (page.upgradedFrom != null) put("triedHttps", true) }))
    }

    private fun becameFile(file: DownloadInfo, tabId: String) = ok {
        put("loaded", false); put("tabId", tabId)
        putJsonObject("download") {
            put("file", file.file); put("status", file.status); put("bytes", file.bytes)
            file.mime?.let { put("mime", it) }
            file.error?.let { put("error", it) }
        }
        put("hint", Feedback.format("navigate_became_download", "file" to file.file, "status" to file.status))
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("url")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog) = openedPage(name, r)
}

/** The page a step ended on, as a fact for the check at the end. */
internal fun openedPage(tool: String, r: ToolExecution): List<Observation> {
    val url = r.content.text("url")?.takeIf { r.worked } ?: return emptyList()
    val title = r.content.text("title")
    val status = r.content.whole("httpStatus")
    return fromPage(ObsKind.Fact, "$tool:${if (r.content.text("tabId") != null && tool == "web_tabs") "\nTab ${r.content.text("tabId")}: " else " "}${pageLine(url, title)}" + (status?.let { ", HTTP status $it" } ?: ""), null)
}

private fun pageLine(url: String, title: String?) = "URL $url" + (title?.let { ", page title \"$it\"" } ?: "")

internal object TabsTool : WebTool(
    "web_tabs", Verb.Tabs, Risk.Write, "Switch tab",
    linkedMapOf("action" to str("What to do.", listOf("list", "switch", "close")), "tabId" to str("Tab to switch to or close; required for switch and close.")), listOf("action"),
) {
    override val logged get() = true

    override suspend fun work(a: Args, port: WebPort, ctx: ToolContext): ToolExecution {
        val action = a.choice("action", listOf("list", "switch", "close"), "must be list, switch or close")
        val id = a.str("tabId", max = 200)
        if (action == "list") {
            val tabs = port.tabs()
            return ok { putJsonArray("tabs") { tabs.forEach { t -> addJsonObject { put("tabId", t.tabId); put("title", t.title); put("url", t.url); put("current", t.current) } } } }
        }
        if (id == null) throw ArgError("tabId", "required for $action")
        if (action == "switch") {
            val tab = port.switchTab(id) ?: return noSuchTab(id)
            ctx.forgetScreen()
            ctx.web!!.dwell.seen(tab.url)
            return ok { put("tabId", tab.tabId); put("title", tab.title); put("url", tab.url) }
        }
        if (!port.closeTab(id)) return noSuchTab(id)
        ctx.forgetScreen()
        return ok { put("closed", id) }
    }

    private fun noSuchTab(id: String) = fail("tab_not_found", Feedback.format("tab_not_found", "id" to id))

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = listOfNotNull(o.argStr("action"), o.argStr("tabId")).joinToString(" ")

    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (!r.worked) return emptyList()
        if ("tabs" !in r.content) return openedPage(name, r)
        val lines = r.content.list("tabs").filterIsInstance<JsonObject>().map { "Tab ${it.text("tabId")}: ${pageLine(it.text("url").orEmpty(), it.text("title"))}" }
        return fromPage(ObsKind.Fact, lines.joinToString("\n", "$name:\n"), null)
    }
}

internal object SiteModeTool : WebTool(
    "web_site_mode", Verb.SiteMode, Risk.Write, "Switch page version", linkedMapOf("mode" to str("Version of the site to use.", listOf("desktop", "mobile"))), listOf("mode"),
) {
    override suspend fun work(a: Args, port: WebPort, ctx: ToolContext): ToolExecution {
        val mode = a.choice("mode", listOf("desktop", "mobile"), "must be desktop or mobile")
        val done = try { port.setSiteMode(mode == "mobile") } catch (_: UnsupportedOperationException) { return failCode("site_mode_unavailable") }
            ?: return failCode("no_tab_open")
        ctx.forgetScreen()
        return ok { put("site", done.host); put("mode", if (done.mobile) "mobile" else "desktop"); put("reloaded", done.reloaded) }
    }
}

internal object KeepOpenTool : WebTool(
    "web_keep_open", Verb.KeepOpen, Risk.Write, "Keep page open",
    linkedMapOf(
        "reason" to str("Why this page must keep running after the task, in a few words (e.g. the user wants the video to keep playing)."),
        "keep" to bool("false takes back an earlier keep in this task (default true)."),
    ), listOf("reason"), listOf("hours" to KEEP_OPEN_HOURS),
) {
    override val logged get() = true

    override suspend fun work(a: Args, port: WebPort, ctx: ToolContext): ToolExecution {
        val reason = a.str("reason", max = 200)!!
        val keep = a.bool("keep", true)
        val r = try { port.keepOpen(keep, reason) } catch (_: UnsupportedOperationException) { return failCode("keep_open_unavailable") }
            ?: return failCode("no_tab_open")
        return ok {
            put("keep", r.keep)
            r.tabId?.let { put("tabId", it) }
            r.host?.let { put("site", it) }
            r.title?.takeIf { it.isNotBlank() }?.let { put("title", it) }
            if (r.keep) { put("hours", r.hours); r.replaces?.let { put("replaces", it) } }
            put("hint", when {
                !r.keep -> Feedback["keep_open.taken_back"]
                r.replaces != null -> Feedback.format("keep_open.replaces", "hours" to r.hours, "site" to r.replaces)
                else -> Feedback.format("keep_open.kept", "hours" to r.hours)
            })
        }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("reason")
}
