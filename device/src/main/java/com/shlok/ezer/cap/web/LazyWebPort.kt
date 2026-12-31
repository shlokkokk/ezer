package com.shlok.ezer.cap.web

import com.shlok.ezer.core.device.access.AppAccessPolicy
import com.shlok.ezer.core.engine.screen.ScreenCheck
import com.shlok.ezer.core.engine.screen.access.AfterTaskMarks
import com.shlok.ezer.core.engine.web.CapturedResponse
import com.shlok.ezer.core.engine.web.DownloadInfo
import com.shlok.ezer.core.engine.web.EvalJs
import com.shlok.ezer.core.engine.web.NavResult
import com.shlok.ezer.core.engine.web.PageRead
import com.shlok.ezer.core.engine.web.PageText
import com.shlok.ezer.core.engine.web.ScriptBridge
import com.shlok.ezer.core.engine.web.ScriptRun
import com.shlok.ezer.core.engine.web.TabInfo
import com.shlok.ezer.core.engine.web.WaitKind
import com.shlok.ezer.core.engine.web.WaitOutcome
import com.shlok.ezer.core.engine.web.WebPoint
import com.shlok.ezer.core.engine.web.WebPort
import com.shlok.ezer.core.engine.web.WebTabCrashed
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.AppCopy
import com.shlok.ezer.core.screen.uistate.AppWait
import com.shlok.ezer.core.screen.uistate.KeyCombo
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.SystemAction
import com.shlok.ezer.core.screen.uistate.SystemActionResult
import com.shlok.ezer.core.screen.uistate.SystemCommandResult
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import com.shlok.ezer.core.screen.uistate.WheelOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

class LazyWebPort(private val create: suspend () -> WebPort) : WebPort {
    private val lock = Mutex()
    @Volatile private var port: WebPort? = null

    val created: Boolean get() = port != null

    private suspend fun built(): WebPort = lock.withLock {
        port ?: try {
            create().also { port = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw WebTabCrashed(UNAVAILABLE).apply { initCause(e) }
        }
    }

    override suspend fun navigate(url: String, newTab: Boolean): NavResult = built().navigate(url, newTab)

    override val appAccess: AppAccessPolicy get() = port?.appAccess ?: AppAccessPolicy.ALLOW
    override suspend fun checkAppAccess() { port?.checkAppAccess() }

    
    suspend fun prepare(): Boolean = try {
        built()
        true
    } catch (e: WebTabCrashed) {
        false
    }

    override suspend fun snapshot(): ScreenSnapshot = port?.snapshot() ?: EMPTY
    override suspend fun peek(): ScreenSnapshot = port?.peek() ?: EMPTY
    override suspend fun screenshotPng(): ByteArray? = port?.screenshotPng()
    override suspend fun readVisibleText(): List<VisibleTextLine>? = port?.readVisibleText()
    override suspend fun tapRef(ref: String, snapshotId: String) = port?.tapRef(ref, snapshotId) ?: NO_TAB
    override suspend fun tapXY(x: Int, y: Int) = port?.tapXY(x, y) ?: NO_TAB
    override suspend fun doubleTapRef(ref: String, snapshotId: String) = port?.doubleTapRef(ref, snapshotId) ?: NO_TAB
    override suspend fun doubleTapXY(x: Int, y: Int) = port?.doubleTapXY(x, y) ?: NO_TAB
    override suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long) = port?.longPressRef(ref, snapshotId, holdMs) ?: NO_TAB
    override suspend fun longPressXY(x: Int, y: Int, holdMs: Long) = port?.longPressXY(x, y, holdMs) ?: NO_TAB
    override suspend fun typeText(ref: String?, snapshotId: String?, text: String) = port?.typeText(ref, snapshotId, text) ?: NO_TAB
    override suspend fun clearText(ref: String?, snapshotId: String?) = port?.clearText(ref, snapshotId) ?: NO_TAB
    override suspend fun typeAt(x: Int, y: Int, text: String) = port?.typeAt(x, y, text) ?: NO_TAB
    override suspend fun clearAt(x: Int, y: Int) = port?.clearAt(x, y) ?: NO_TAB
    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean) = port?.scroll(ref, snapshotId, down) ?: NO_TAB
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = port?.swipe(x1, y1, x2, y2, durationMs) ?: NO_TAB
    override suspend fun idleScroll(fraction: Double): Boolean = port?.idleScroll(fraction) ?: false
    override suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long): ActionResult =
        port?.gesture(paths, durationMs) ?: ActionResult.Failed("unsupported")
    override suspend fun back() = port?.back() ?: NO_TAB
    override suspend fun pressKey(keyCode: Int) = port?.pressKey(keyCode) ?: NO_TAB
    override suspend fun openApp(packageName: String, cold: Boolean) = port?.openApp(packageName, cold) ?: NO_TAB
    override suspend fun openAppCopy(packageName: String, userId: Int, cold: Boolean): ActionResult =
        port?.openAppCopy(packageName, userId, cold) ?: ActionResult.Failed("unsupported")
    override suspend fun awaitAppFree(packageName: String, userId: Int?, timeoutMs: Long): AppWait =
        port?.awaitAppFree(packageName, userId, timeoutMs) ?: AppWait.Unsupported
    override suspend fun openLink(action: String?, uri: String?, packageName: String?): ActionResult =
        port?.openLink(action, uri, packageName) ?: ActionResult.Failed("unsupported")
    override suspend fun shareText(packageName: String, text: String): ActionResult =
        port?.shareText(packageName, text) ?: ActionResult.Failed("unsupported")
    override val canShareAudio: Boolean get() = port?.canShareAudio ?: false
    override suspend fun shareAudio(packageName: String, path: String, text: String?): ActionResult =
        port?.shareAudio(packageName, path, text) ?: ActionResult.Failed("unsupported")
    override val canShareImage: Boolean get() = port?.canShareImage ?: false
    override suspend fun shareImage(packageName: String, path: String, text: String?): ActionResult =
        port?.shareImage(packageName, path, text) ?: ActionResult.Failed("unsupported")
    override val canShareVideo: Boolean get() = port?.canShareVideo ?: false
    override suspend fun shareVideo(packageName: String, path: String, text: String?): ActionResult =
        port?.shareVideo(packageName, path, text) ?: ActionResult.Failed("unsupported")
    override suspend fun takeUserApp(): ActionResult = port?.takeUserApp() ?: ActionResult.Failed("unsupported")
    override suspend fun presentToUser(): ActionResult = port?.presentToUser() ?: ActionResult.Failed("nothing_to_present")
    override suspend fun skipScan(thorough: Boolean, ids: List<String>) = port?.skipScan(thorough, ids)
    override val splashMemory get() = port?.splashMemory ?: com.shlok.ezer.core.screen.uistate.SplashMemory.None
    override suspend fun pageContent(cap: Int) = port?.pageContent(cap)
    override suspend fun clickSkip(key: Int) = port?.clickSkip(key) ?: false
    override suspend fun tapSkip(x: Int, y: Int) = port?.tapSkip(x, y) ?: false
    override fun uiChanges() = port?.uiChanges() ?: kotlinx.coroutines.flow.emptyFlow()
    override suspend fun systemAction(action: SystemAction): SystemActionResult =
        port?.systemAction(action) ?: SystemActionResult(ActionResult.Failed("unsupported"))
    override suspend fun bulkCalendarInsert(events: List<SystemAction.AddCalendarEvent>): SystemActionResult =
        port?.bulkCalendarInsert(events) ?: SystemActionResult(ActionResult.Failed(SystemActionResult.NOT_SUPPORTED))
    override suspend fun setWheel(ref: String, snapshotId: String, value: String): WheelOutcome =
        port?.setWheel(ref, snapshotId, value) ?: WheelOutcome(false, null, null, 0, "none", error = "unsupported")
    override suspend fun waitStable(timeoutMs: Long) = port?.waitStable(timeoutMs) ?: true
    override suspend fun awaitChange(timeoutMs: Long): Boolean = port?.awaitChange(timeoutMs) ?: super.awaitChange(timeoutMs)
    override suspend fun waitFor(condition: String, value: String?, timeoutMs: Long): Boolean =
        port?.waitFor(condition, value, timeoutMs) ?: false
    override suspend fun nextEvent(kind: String, packageName: String?, timeoutMs: Long) =
        port?.nextEvent(kind, packageName, timeoutMs)
    override suspend fun watchEvents(kind: String, packageName: String?, durationMs: Long, maxEvents: Int) =
        port?.watchEvents(kind, packageName, durationMs, maxEvents) ?: emptyList()
    override suspend fun systemCommand(command: String): SystemCommandResult? = port?.systemCommand(command)
    override suspend fun listApps(): List<Pair<String, String>> = port?.listApps().orEmpty()
    override suspend fun otherProfiles(): Map<String, List<String>> = port?.otherProfiles().orEmpty()
    override suspend fun appCopies(): List<AppCopy> = port?.appCopies().orEmpty()
    override val afterTask: AfterTaskMarks? get() = port?.afterTask
    override suspend fun checkScreen(): ScreenCheck? = port?.checkScreen()
    override suspend fun isProtected() = port?.isProtected() ?: false
    override suspend fun frameGrid() = port?.frameGrid()
    override suspend fun readPage(maxChars: Int, offset: Int, scrollLazy: Boolean): PageText =
        port?.readPage(maxChars, offset, scrollLazy) ?: PageText("", "", "", emptyList(), emptyList(), false, null)
    
    override suspend fun read(req: PageRead): PageText =
        if (req.url != null) built().read(req) else port?.read(req) ?: PageText("", "", "", emptyList(), emptyList(), false, null)
    override suspend fun evaluate(script: String, timeoutMs: Long, args: JsonObject?): EvalJs =
        port?.evaluate(script, timeoutMs, args) ?: EvalJs.Failed(NO_TAB_CODE, "No web page is open.")
    override suspend fun tabs(): List<TabInfo> = port?.tabs().orEmpty()
    override suspend fun switchTab(tabId: String): TabInfo? = port?.switchTab(tabId)
    override suspend fun closeTab(tabId: String) = port?.closeTab(tabId) ?: false
    override suspend fun downloads(): List<DownloadInfo> = port?.downloads() ?: throw UnsupportedOperationException("downloads are not available yet")
    override suspend fun upload(ref: String, snapshotId: String, paths: List<String>) = port?.upload(ref, snapshotId, paths) ?: NO_TAB
    override suspend fun historyBack() = port?.historyBack() ?: NO_TAB
    override suspend fun setSiteMode(mobile: Boolean) = port?.setSiteMode(mobile)
    override suspend fun siteMode(): String? = port?.siteMode()
    override suspend fun keepOpen(keep: Boolean, reason: String) = port?.keepOpen(keep, reason)
    override suspend fun runScript(code: String, timeoutMs: Long, bridge: ScriptBridge): ScriptRun =
        port?.runScript(code, timeoutMs, bridge) ?: ScriptRun.Failed(NO_TAB_CODE, "No web page is open.")
    override suspend fun hover(at: WebPoint) = port?.hover(at) ?: NO_TAB
    override suspend fun drag(from: WebPoint, to: WebPoint, steps: Int) = port?.drag(from, to, steps) ?: NO_TAB
    override suspend fun selectOption(ref: String, snapshotId: String, option: String) = port?.selectOption(ref, snapshotId, option) ?: NO_TAB
    override suspend fun pressCombo(combo: KeyCombo) = port?.pressCombo(combo) ?: NO_TAB
    override suspend fun answerDialog(accept: Boolean, text: String?) = port?.answerDialog(accept, text) ?: NO_TAB
    override suspend fun captures(urlContains: String?, method: String?, sinceLastAction: Boolean): List<CapturedResponse> =
        port?.captures(urlContains, method, sinceLastAction).orEmpty()
    override suspend fun capture(id: String): CapturedResponse? = port?.capture(id)
    override suspend fun waitFor(kind: WaitKind, value: String?, timeoutMs: Long): WaitOutcome =
        port?.waitFor(kind, value, timeoutMs) ?: WaitOutcome(kind == WaitKind.TEXT_ABSENT, 0, null)

    private companion object {
        const val UNAVAILABLE = "browser"
        const val NO_TAB_CODE = "no_tab_open"
        val NO_TAB = ActionResult.Failed(NO_TAB_CODE)
        val EMPTY = ScreenSnapshot("w-none-empty", null, emptyList(), 0, 0, hasWindow = false)
    }
}
