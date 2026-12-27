package com.shlok.ezer.core.assembly

import com.shlok.ezer.core.cap.web.CapturedResponse as OldCapturedResponse
import com.shlok.ezer.core.cap.web.DevtoolsUnavailable as OldDevtoolsUnavailable
import com.shlok.ezer.core.cap.web.DownloadInfo as OldDownloadInfo
import com.shlok.ezer.core.cap.web.EvalJs as OldEvalJs
import com.shlok.ezer.core.cap.web.PageRead as OldPageRead
import com.shlok.ezer.core.cap.web.PageText as OldPageText
import com.shlok.ezer.core.cap.web.ReadQuality as OldReadQuality
import com.shlok.ezer.core.cap.web.ScriptAbort as OldScriptAbort
import com.shlok.ezer.core.cap.web.ScriptBridge as OldScriptBridge
import com.shlok.ezer.core.cap.web.ScriptRun as OldScriptRun
import com.shlok.ezer.core.cap.web.TabInfo as OldTabInfo
import com.shlok.ezer.core.cap.web.WaitKind as OldWaitKind
import com.shlok.ezer.core.cap.web.WebDialogOpen as OldWebDialogOpen
import com.shlok.ezer.core.cap.web.WebPoint as OldWebPoint
import com.shlok.ezer.core.cap.web.WebPort as OldWebPort
import com.shlok.ezer.core.cap.web.WebTabCrashed as OldWebTabCrashed
import com.shlok.ezer.core.cap.web.WebTabHandedOver as OldWebTabHandedOver
import com.shlok.ezer.core.cap.web.WebTabIsUsers as OldWebTabIsUsers
import com.shlok.ezer.core.engine.web.CapturedResponse
import com.shlok.ezer.core.engine.web.DevtoolsUnavailable
import com.shlok.ezer.core.engine.web.DownloadInfo
import com.shlok.ezer.core.engine.web.EvalJs
import com.shlok.ezer.core.engine.web.ExternalLink
import com.shlok.ezer.core.engine.web.KeepOpenResult
import com.shlok.ezer.core.engine.web.NavResult
import com.shlok.ezer.core.engine.web.PageRead
import com.shlok.ezer.core.engine.web.PageText
import com.shlok.ezer.core.engine.web.ReadQuality
import com.shlok.ezer.core.engine.web.ReadVerdict
import com.shlok.ezer.core.engine.web.ScriptAbort
import com.shlok.ezer.core.engine.web.ScriptBridge
import com.shlok.ezer.core.engine.web.ScriptRun
import com.shlok.ezer.core.engine.web.SiteModeResult
import com.shlok.ezer.core.engine.web.TabInfo
import com.shlok.ezer.core.engine.web.WaitKind
import com.shlok.ezer.core.engine.web.WaitOutcome
import com.shlok.ezer.core.engine.web.WebDialogOpen
import com.shlok.ezer.core.engine.web.WebPoint
import com.shlok.ezer.core.engine.web.WebPort
import com.shlok.ezer.core.engine.web.WebTabCrashed
import com.shlok.ezer.core.engine.web.WebTabHandedOver
import com.shlok.ezer.core.engine.web.WebTabIsUsers
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.KeyCombo
import com.shlok.ezer.core.screen.uistate.ScreenPort
import kotlinx.serialization.json.JsonObject

/** Adapts the legacy [OldWebPort] into the engine [WebPort]. */
internal class LegacyWebPortAdapter(private val p: OldWebPort) : WebPort, ScreenPort by p {
    private inline fun <T> x(f: () -> T): T = try {
        f()
    } catch (e: OldWebTabCrashed) {
        throw WebTabCrashed(e.tabId)
    } catch (e: OldWebTabHandedOver) {
        throw WebTabHandedOver(e.tabId)
    } catch (e: OldWebTabIsUsers) {
        throw WebTabIsUsers(e.tabId)
    } catch (e: OldWebDialogOpen) {
        throw WebDialogOpen(e.tabId)
    } catch (_: OldDevtoolsUnavailable) {
        throw DevtoolsUnavailable()
    } catch (e: OldScriptAbort) {
        throw ScriptAbort(e.error, e.message.orEmpty())
    }

    private fun OldTabInfo.n() = TabInfo(tabId, url, title, current)
    private fun OldDownloadInfo.n() = DownloadInfo(file, bytes, mime, status, error)
    private fun OldReadQuality.n() = ReadQuality(chars, textDensity, ReadVerdict.valueOf(verdict.name), cause, published, updated, dialogs, folded)
    private fun OldPageText.n() = PageText(url, title, text, links, images, truncated, nextOffset, quality?.n(), netError)
    private fun OldCapturedResponse.n() = CapturedResponse(
        id, url, method, type, status, mime, size, fromCache,
        CapturedResponse.State.valueOf(state.name), error, startedMs, body, bodyTruncated, bodyNote,
    )
    private fun WebPoint.o(): OldWebPoint = when (this) {
        is WebPoint.Ref -> OldWebPoint.Ref(ref, snapshotId)
        is WebPoint.Xy -> OldWebPoint.Xy(x, y)
    }

    override suspend fun navigate(url: String, newTab: Boolean) = x {
        p.navigate(url, newTab).let {
            NavResult(
                it.tab.n(), it.loaded, it.httpStatus, it.newTab,
                it.externalLink?.let { l -> ExternalLink(l.url, l.packageName) },
                it.settled, it.netError, it.upgradedFrom, it.download?.n(), it.dialog,
            )
        }
    }

    override suspend fun historyBack(): ActionResult = x { p.historyBack() }
    override suspend fun readPage(maxChars: Int, offset: Int, scrollLazy: Boolean) = x { p.readPage(maxChars, offset, scrollLazy).n() }
    override suspend fun read(req: PageRead) = x { p.read(OldPageRead(req.maxChars, req.offset, req.unfold, req.url, req.lazy)).n() }

    override suspend fun evaluate(script: String, timeoutMs: Long, args: JsonObject?): EvalJs = x {
        when (val r = p.evaluate(script, timeoutMs, args)) {
            is OldEvalJs.Ok -> EvalJs.Ok(r.json, r.truncated, r.fresh)
            is OldEvalJs.Failed -> EvalJs.Failed(r.error, r.message)
        }
    }

    override suspend fun runScript(code: String, timeoutMs: Long, bridge: ScriptBridge): ScriptRun = x {
        when (val r = p.runScript(code, timeoutMs, object : OldScriptBridge {
            override suspend fun call(op: String, args: JsonObject) = try {
                bridge.call(op, args)
            } catch (e: ScriptAbort) {
                throw OldScriptAbort(e.error, e.message.orEmpty())
            }
            override fun log(text: String) = bridge.log(text)
        })) {
            is OldScriptRun.Done -> ScriptRun.Done(r.valueJson)
            is OldScriptRun.Failed -> ScriptRun.Failed(r.error, r.message, r.line)
            else -> ScriptRun.Navigated
        }
    }

    override suspend fun tabs() = x { p.tabs().map { it.n() } }
    override suspend fun switchTab(tabId: String) = x { p.switchTab(tabId)?.n() }
    override suspend fun closeTab(tabId: String) = x { p.closeTab(tabId) }
    override suspend fun siteMode() = x { p.siteMode() }
    override suspend fun setSiteMode(mobile: Boolean) = x { p.setSiteMode(mobile)?.let { SiteModeResult(it.host, it.mobile, it.reloaded) } }
    override suspend fun keepOpen(keep: Boolean, reason: String) = x {
        p.keepOpen(keep, reason)?.let { KeepOpenResult(it.keep, it.tabId, it.url, it.title, it.host, it.hours, it.replaces) }
    }
    override suspend fun downloads() = x { p.downloads().map { it.n() } }
    override suspend fun upload(ref: String, snapshotId: String, paths: List<String>) = x { p.upload(ref, snapshotId, paths) }
    override suspend fun hover(at: WebPoint) = x { p.hover(at.o()) }
    override suspend fun drag(from: WebPoint, to: WebPoint, steps: Int) = x { p.drag(from.o(), to.o(), steps) }
    override suspend fun selectOption(ref: String, snapshotId: String, option: String) = x { p.selectOption(ref, snapshotId, option) }
    override suspend fun pressCombo(combo: KeyCombo) = x { p.pressCombo(combo) }
    override suspend fun answerDialog(accept: Boolean, text: String?) = x { p.answerDialog(accept, text) }
    override suspend fun captures(urlContains: String?, method: String?, sinceLastAction: Boolean) = x { p.captures(urlContains, method, sinceLastAction).map { it.n() } }
    override suspend fun capture(id: String) = x { p.capture(id)?.n() }
    override suspend fun waitFor(kind: WaitKind, value: String?, timeoutMs: Long) = x {
        p.waitFor(OldWaitKind.valueOf(kind.name), value, timeoutMs).let { WaitOutcome(it.met, it.waitedMs, it.url) }
    }
}
