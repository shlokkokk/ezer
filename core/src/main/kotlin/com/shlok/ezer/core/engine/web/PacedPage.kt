package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.DwellStop
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot

/**
 * The page as the screen tools use it. What can open another page waits for the stay on this one to end, and typing does not. Back means the
 * history of the page: the back key of the phone would leave the browser. The site stands where an app has its package.
 */
internal class PacedPage(private val port: WebPort, private val dwell: PageDwell) : ScreenPort by port {
    override suspend fun snapshot(): ScreenSnapshot = noted(port.snapshot())
    override suspend fun peek(): ScreenSnapshot = noted(port.peek())

    override suspend fun back() = paced { port.historyBack() }
    override suspend fun pressKey(keyCode: Int) = paced { port.pressKey(keyCode) }
    override suspend fun tapRef(ref: String, snapshotId: String) = paced { port.tapRef(ref, snapshotId) }
    override suspend fun doubleTapRef(ref: String, snapshotId: String) = paced { port.doubleTapRef(ref, snapshotId) }
    override suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long) = paced { port.longPressRef(ref, snapshotId, holdMs) }

    // A point is only right as long as the page stays where it was.
    override suspend fun tapXY(x: Int, y: Int) = paced(mayScroll = false) { port.tapXY(x, y) }
    override suspend fun doubleTapXY(x: Int, y: Int) = paced(mayScroll = false) { port.doubleTapXY(x, y) }
    override suspend fun longPressXY(x: Int, y: Int, holdMs: Long) = paced(mayScroll = false) { port.longPressXY(x, y, holdMs) }
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = paced(mayScroll = false) { port.swipe(x1, y1, x2, y2, durationMs) }

    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean): ActionResult {
        if (!down) return port.scroll(ref, snapshotId, false)
        return paced(opens = false) {
            val before = dwell.scrollMark(port)
            port.scroll(ref, snapshotId, true).also { dwell.afterScroll(port, before) }
        }
    }

    private suspend fun paced(mayScroll: Boolean = true, opens: Boolean = true, act: suspend () -> ActionResult): ActionResult {
        try {
            dwell.before(port = port.takeIf { mayScroll }, gate = opens)
        } catch (e: DwellStop) {
            return ActionResult.Failed(e.code, e.detail)
        }
        return act()
    }

    private fun noted(shot: ScreenSnapshot): ScreenSnapshot {
        val url = shot.web?.url ?: return shot
        dwell.seen(url)
        return shot.copy(packageName = WebUrlPolicy.host(url))
    }
}
