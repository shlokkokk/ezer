package com.shlok.ezer.core.engine.self

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Risk as StepRisk
import com.shlok.ezer.core.engine.general.GeneralTool
import com.shlok.ezer.core.engine.general.answer
import com.shlok.ezer.core.engine.general.choice
import com.shlok.ezer.core.engine.general.flagField
import com.shlok.ezer.core.engine.general.textField
import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.failed
import com.shlok.ezer.core.engine.tool.textAt
import com.shlok.ezer.core.self.SelfPort
import com.shlok.ezer.core.self.SelfResult
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** A tool for the browser the user looks at. Its page can be lent to a task, and then nothing may be put in its place. */
internal abstract class UserBrowserTool(name: String, verb: Verb, risk: Risk, leaves: Leaves, label: String, protected val port: SelfPort) : GeneralTool(name, verb, risk, leaves, label, offScreen = true) {
    override val logged get() = true

    /** It leaves the app, but no mode needs a question for it. */
    override fun judged(args: JsonObject) = if (risk == Risk.External) StepRisk(ActionRisk.External, quiet = true) else null

    protected suspend fun opened(show: Boolean, what: String, open: suspend () -> SelfResult): ToolExecution {
        val now = port.browserState()
        return when {
            now.loaned -> failed("page_in_use", "That page is borrowed by a task right now; do not take it over.")
            !show && !now.multiTab -> failed("not_supported", "Background tabs need multi-tab; open the $what in the browser instead.")
            else -> open().told()
        }
    }

    protected fun SelfResult.told() = ToolExecution(words())

    protected companion object {
        const val BAD_SITE = "host must be a site host such as example.com"
    }
}

internal class SitesTool(private val port: SelfPort) : GeneralTool("ezer_sites", Verb.SelfSites, Risk.Read, Leaves.Nothing, "Check site sign-ins") {
    override val sheet = sheet()

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val sites = port.sites()
        return answer { putJsonArray("sites") { sites.forEach { addJsonObject { put("host", it.host); put("loggedIn", it.loggedIn); if (it.challenged) put("challenged", true) } } } }
    }
}

internal class UserPageTool(private val port: SelfPort) : GeneralTool("ezer_user_page", Verb.SelfUserPage, Risk.Read, Leaves.Nothing, "Check the page you’re viewing") {
    override val sheet = sheet()

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val page = port.browserState()
        return answer {
            put("pageOpen", page.pageOpen)
            for ((name, value) in listOf("host" to page.host, "title" to page.title, "url" to page.url)) value?.let { put(name, it) }
            put("loaned", page.loaned); put("multiTab", page.multiTab)
        }
    }
}

internal class OpenInBrowserTool(port: SelfPort) : UserBrowserTool("ezer_open_in_browser", Verb.SelfOpenBrowser, Risk.External, Leaves.Screen, "Open in your browser", port) {
    override val sheet = sheet("url" to textField("http/https URL to open in the user's browser."), "show" to flagField("Switch to the page now (default true). Background tabs need multi-tab support."), required = listOf("url"))

    override fun logTarget(args: JsonObject) = args.textAt("url")?.let { UserLinks.host(it) ?: it }
    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val url = args.text("url")!!.trim()
        UserLinks.check(url)?.let { return failed("invalid_url", it) }
        val show = args.flag("show") ?: true
        return opened(show, "page") { port.openInBrowser(url, show, args.text("reason")) }
    }
}

internal class SearchInBrowserTool(port: SelfPort) : UserBrowserTool("ezer_search_in_browser", Verb.SelfSearch, Risk.External, Leaves.Screen, "Search in your browser", port) {
    override val sheet = sheet("query" to textField("What to search for, 1-200 characters."), "show" to flagField("Switch to the results now (default true)."), required = listOf("query"))

    override fun logTarget(args: JsonObject) = args.textAt("query")
    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val query = args.text("query", max = 200)!!.trim()
        val show = args.flag("show") ?: true
        return opened(show, "results") { port.searchInBrowser(query, show) }
    }
}

internal class LoginSiteTool(port: SelfPort) : UserBrowserTool("ezer_login_site", Verb.SelfLogin, Risk.External, Leaves.Phone, "Sign in to a site", port) {
    override val sheet = sheet("host" to textField("Site host to sign in to, e.g. example.com."), required = listOf("host"))

    override fun logTarget(args: JsonObject) = args.textAt("host")
    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val host = UserLinks.hostOf(args.text("host")!!) ?: return failed("invalid_host", BAD_SITE)
        return opened(show = true, "page") { port.loginSite(host) }
    }
}

internal class ConfirmLoginTool(port: SelfPort) : UserBrowserTool("ezer_confirm_login", Verb.SelfConfirmLogin, Risk.Write, Leaves.Phone, "Confirm sign-in", port) {
    override val sheet = sheet()
    override suspend fun run(args: ToolArgs, call: RunningCall) = port.confirmLogin().told()
}

internal class FavoritesTool(port: SelfPort) : UserBrowserTool("ezer_favorites", Verb.SelfFavorites, Risk.Write, Leaves.Phone, "Frequently used sites", port) {
    override val sheet = sheet("op" to textField("list (default), add, or remove.", OPS), "host" to textField("Site host for add/remove, e.g. example.com."))

    override fun logTarget(args: JsonObject) = listOfNotNull(args.textAt("op"), args.textAt("host")).joinToString(" ").ifEmpty { null }
    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val op = args.choice("op", OPS) ?: OPS.first()
        val host = if (op == OPS.first()) null else {
            val named = args.text("host") ?: return failed("missing_host", "host is required for add and remove.")
            UserLinks.hostOf(named) ?: return failed("invalid_host", BAD_SITE)
        }
        val now = port.favorites(op, host)
        return answer { putJsonArray("favorites") { now.forEach { addJsonObject { put("host", it.host); put("loggedIn", it.loggedIn) } } } }
    }

    private companion object { val OPS = listOf("list", "add", "remove") }
}
