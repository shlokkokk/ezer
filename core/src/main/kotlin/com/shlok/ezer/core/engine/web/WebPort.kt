package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.KeyCombo
import com.shlok.ezer.core.screen.uistate.PageDialog
import com.shlok.ezer.core.screen.uistate.ScreenPort
import kotlinx.serialization.json.JsonObject

const val DEVTOOLS_UNAVAILABLE: String = "devtools_unavailable"
const val NO_DIALOG: String = "no_dialog"
const val DIALOG_OPEN: String = "dialog_open"

/** The browser of the app as the web tools see it. What a device cannot do keeps its default, which says so. */
interface WebPort : ScreenPort {
    suspend fun navigate(url: String, newTab: Boolean): NavResult
    suspend fun historyBack(): ActionResult

    /** The page as text, from [offset] on. [scrollLazy]: goes through the page first, so that it loads what it only loads when seen. */
    suspend fun readPage(maxChars: Int, offset: Int, scrollLazy: Boolean = true): PageText

    suspend fun read(req: PageRead): PageText {
        if (req.url != null) throw UnsupportedOperationException("background reads are not available")
        return readPage(req.maxChars, req.offset, req.lazy)
    }

    /** Runs a script that can only read. */
    suspend fun evaluate(script: String, timeoutMs: Long, args: JsonObject? = null): EvalJs

    /** Runs a script that acts through [bridge]. */
    suspend fun runScript(code: String, timeoutMs: Long, bridge: ScriptBridge): ScriptRun = throw DevtoolsUnavailable()

    suspend fun tabs(): List<TabInfo>
    suspend fun switchTab(tabId: String): TabInfo?
    suspend fun closeTab(tabId: String): Boolean

    /** The kind of site in use, `desktop` or `mobile`. */
    suspend fun siteMode(): String? = null
    suspend fun setSiteMode(mobile: Boolean): SiteModeResult? = throw UnsupportedOperationException("site mode is not available")

    /** Keeps the current page for the user after the task. */
    suspend fun keepOpen(keep: Boolean, reason: String): KeepOpenResult? =
        throw UnsupportedOperationException("keeping a page open is not available")

    suspend fun downloads(): List<DownloadInfo>
    suspend fun upload(ref: String, snapshotId: String, paths: List<String>): ActionResult

    suspend fun hover(at: WebPoint): ActionResult = unavailable()
    suspend fun drag(from: WebPoint, to: WebPoint, steps: Int): ActionResult = unavailable()
    suspend fun selectOption(ref: String, snapshotId: String, option: String): ActionResult = unavailable()
    suspend fun pressCombo(combo: KeyCombo): ActionResult = unavailable()
    suspend fun answerDialog(accept: Boolean, text: String?): ActionResult = ActionResult.Failed(NO_DIALOG)

    /** The data the page got, oldest first and without bodies. */
    suspend fun captures(urlContains: String?, method: String?, sinceLastAction: Boolean): List<CapturedResponse> = throw DevtoolsUnavailable()
    suspend fun capture(id: String): CapturedResponse? = throw DevtoolsUnavailable()

    suspend fun waitFor(kind: WaitKind, value: String?, timeoutMs: Long): WaitOutcome = throw DevtoolsUnavailable()
}

private fun unavailable() = ActionResult.Failed(DEVTOOLS_UNAVAILABLE)

data class NavResult(
    val tab: TabInfo, val loaded: Boolean, val httpStatus: Int?, val newTab: Boolean,
    /** The address belongs to an app, so nothing was loaded. */
    val externalLink: ExternalLink? = null,
    /** False: still loading things when the time was up. */
    val settled: Boolean? = null,
    val netError: String? = null,
    /** The address that was asked for, when the page was opened over https instead. */
    val upgradedFrom: String? = null,
    /** The address was a file. */
    val download: DownloadInfo? = null,
    val dialog: PageDialog? = null,
)

data class DownloadInfo(val file: String, val bytes: Long, val mime: String?, val status: String, val error: String?)

data class SiteModeResult(val host: String, val mobile: Boolean, val reloaded: Boolean)

data class KeepOpenResult(
    val keep: Boolean, val tabId: String?, val url: String?, val title: String?, val host: String?, val hours: Int,
    /** The page that was kept before; only one can be. */
    val replaces: String? = null,
)

/** Why a kept page closed. */
enum class KeptPageClose(val wire: String) {
    Expired("expired"), Memory("memory"), Crashed("crashed"), User("user"), Replaced("replaced"), AppExit("app_exit");

    companion object { fun of(wire: String?): KeptPageClose? = entries.firstOrNull { it.wire == wire } }
}

sealed interface EvalJs {
    /** [fresh]: nothing is left of what earlier scripts kept, because the page is a new one. */
    data class Ok(val json: String, val truncated: Boolean, val fresh: Boolean = false) : EvalJs
    data class Failed(val error: String, val message: String) : EvalJs
}

enum class WaitKind(val wire: String) {
    TEXT_PRESENT("text_present"), TEXT_ABSENT("text_absent"), NETWORK_IDLE("network_idle"), URL_CONTAINS("url_contains");

    companion object { fun of(wire: String?): WaitKind? = entries.firstOrNull { it.wire == wire } }
}

data class WaitOutcome(val met: Boolean, val waitedMs: Long, val url: String?)

/** A place on the page: an element of a reading, or a point from 0 to 999. */
sealed interface WebPoint {
    data class Ref(val ref: String, val snapshotId: String) : WebPoint
    data class Xy(val x: Int, val y: Int) : WebPoint
}

/** The page is open in the user's own browser. */
class WebTabIsUsers(val tabId: String) : Exception("tab $tabId is the user's own page")

/** The user has taken over the page. */
class WebTabHandedOver(val tabId: String) : Exception("tab $tabId is with the user")

/** The page waits for an answer to its dialog. */
class WebDialogOpen(val tabId: String) : Exception("tab $tabId has a page dialog open")

class WebTabCrashed(val tabId: String) : Exception("tab $tabId crashed")

class DevtoolsUnavailable : Exception("devtools unavailable")
