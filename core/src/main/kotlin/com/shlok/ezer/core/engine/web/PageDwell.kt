package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.run.waitOrSteer
import com.shlok.ezer.core.screen.uistate.DwellInterrupted
import com.shlok.ezer.core.screen.uistate.IdleScroll
import com.shlok.ezer.core.screen.uistate.PageLimitReached
import com.shlok.ezer.core.screen.uistate.PlacePace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** The stay on the pages of one task: notes what was opened, and waits before the task goes on. */
internal class PageDwell(
    private val pacing: PagePacing,
    private val pace: (String) -> PlacePace = { PlacePace.NORMAL },
    private val idle: IdleScroll? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    var onWait: (Long) -> Unit = {}
    var onIdleScroll: (Int) -> Unit = {}

    /** The page has moved by itself, so what was read from it no longer lies where it was. */
    var afterIdle: suspend () -> Unit = {}

    private var lastUrl: String? = null
    private val paces = HashMap<String, PlacePace>()
    @Volatile private var outwardNow: String? = null

    val paced: Boolean get() = pacing.paced

    /** The page now shown. A new place on the same page is no new page. */
    @Synchronized fun seen(url: String) {
        val page = url.substringBefore('#')
        if (page == lastUrl || !(page.startsWith("http://") || page.startsWith("https://"))) return
        lastUrl = page
        pacing.noteLoad(page, clock(), paceOf(page))
    }

    /** A list that grew counts like the next page. */
    @Synchronized fun loadedMore() { lastUrl?.let { pacing.noteLoad(it, clock(), paceOf(it)) } }

    fun userAnswered() = pacing.userAnswered()

    fun outwardStart(site: String) { outwardNow = PagePacing.siteOf(site) }

    fun outwardEnd(site: String, done: Boolean) {
        outwardNow = null
        if (done) pacing.outwardDone(site)
    }

    /**
     * Waits until the stay is over. [url] is where the task goes next, by default the page it is on. Returns how long it waited.
     * [gate]: this opens another page, so the page limit counts. [port]: the page may scroll a little meanwhile.
     */
    suspend fun before(url: String? = null, port: WebPort? = null, gate: Boolean = true): Long {
        if (!paced) return 0
        val (target, shown) = synchronized(this) { (url ?: lastUrl) to lastUrl }
        val host = target?.let(PagePacing::hostOf) ?: return 0
        val pace = synchronized(this) { paceOf(host) }
        if (gate && outwardNow != PagePacing.siteOf(host) && pacing.capReached(host, pace)) {
            throw PageLimitReached(host, pacing.pagesOn(host), pacing.capFor(pace) ?: 0, PageLimitReached.Scope.WEB_PAGES)
        }
        val wait = pacing.waitBefore(host, clock())
        if (wait <= 0) return 0
        val stays = shown != null && PagePacing.siteOf(shown) == PagePacing.siteOf(host)
        if (port != null && idle != null && stays) scrollAndWait(port, idle, wait) else pause(wait)
        pacing.served(host)
        onWait(wait)
        return wait
    }

    private suspend fun scrollAndWait(port: WebPort, idle: IdleScroll, wait: Long) {
        var waited = 0L
        var scrolls = 0
        try {
            for (step in idle.plan(wait)) {
                pause(step.atMs - waited)
                waited = step.atMs
                val moved = try { port.idleScroll(step.fraction) } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
                if (!moved) break
                scrolls++
            }
            pause(wait - waited)
        } finally {
            if (scrolls > 0) onIdleScroll(scrolls)
        }
        if (scrolls > 0) afterIdle()
    }

    private suspend fun pause(ms: Long) { if (ms > 0 && waitOrSteer { sleep(ms) } == null) throw DwellInterrupted() }

    private fun paceOf(urlOrHost: String): PlacePace {
        val host = PagePacing.hostOf(urlOrHost) ?: return PlacePace.NORMAL
        return paces.getOrPut(host) { pace(host) }
    }

    /** Which responses were there before scrolling. Null where nobody can tell. */
    suspend fun scrollMark(port: WebPort): Set<String>? = if (!paced) null else responses(port)?.mapTo(HashSet()) { it.id }

    /** Endless lists load their next part while scrolling. */
    suspend fun afterScroll(port: WebPort, mark: Set<String>?) {
        if (mark != null && responses(port).orEmpty().any { it.id !in mark && it.isPart() }) loadedMore()
    }

    private suspend fun responses(port: WebPort): List<CapturedResponse>? =
        try { port.captures(null, null, false) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    private fun CapturedResponse.isPart(): Boolean {
        val kind = mime.orEmpty().lowercase()
        return state == CapturedResponse.State.DONE && status in 200..299 && (size ?: 0) >= MORE_MIN_BYTES && ("json" in kind || kind.startsWith("text/"))
    }

    companion object { const val MORE_MIN_BYTES: Long = 2_048 }
}
