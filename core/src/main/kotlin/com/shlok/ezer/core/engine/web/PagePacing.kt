package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.net.UrlHost
import com.shlok.ezer.core.screen.uistate.PlacePace
import kotlin.random.Random

/** How long Ezer stays on a page before it goes on, and how many pages of one site a task may open. Without a [random] it never waits. */
class PagePacing private constructor(private val random: Random?, val limits: Limits, val careful: Limits) {
    data class Limits(
        /** After the second page of a site. */
        val firstDwellMs: LongRange = 4_000L..7_000L,
        /** More for every page after that. */
        val perPageMs: LongRange = 600L..1_000L,
        val maxDwellMs: Long = 12_000,
        /** Pages longer ago than this no longer count. */
        val windowMs: Long = 600_000,
        /** Null: as many as the task needs. */
        val pageCap: Int? = null,
    ) {
        companion object {
            /** For sites that are quick to lock people out. */
            val CAREFUL: Limits = Limits(firstDwellMs = 10_000L..16_000L, maxDwellMs = 30_000)
        }
    }

    private class Load(val site: String, val at: Long, val dwellMs: Long)

    private val loads = ArrayDeque<Load>()
    private val pages = HashMap<String, Int>()
    private val lifted = HashSet<String>()

    val paced: Boolean get() = random != null

    /** A page was opened. Returns how long to stay on it. */
    @Synchronized fun noteLoad(url: String, now: Long, pace: PlacePace = PlacePace.NORMAL): Long {
        if (random == null) return 0
        val site = siteOf(url) ?: return 0
        loads.removeAll { now - it.at > maxOf(limits.windowMs, careful.windowMs) }
        val limit = limitsFor(pace)
        val before = loads.count { it.site == site && now - it.at <= limit.windowMs }
        val dwell = if (before == 0) 0 else random.within(limit.firstDwellMs) + (1 until before).sumOf { random.within(limit.perPageMs) }
        loads += Load(site, now, minOf(dwell, limit.maxDwellMs))
        pages.merge(site, 1, Int::plus)
        return loads.last().dwellMs
    }

    /** What is left of the stay on the last page of this site. */
    @Synchronized fun waitBefore(host: String, now: Long): Long {
        val site = siteOf(host) ?: return 0
        // Somewhere else in between is a stay too.
        val last = loads.lastOrNull()?.takeIf { it.site == site } ?: return 0
        // A clock that was set back must not make the stay longer than it was meant to be.
        return (last.at + last.dwellMs - now).coerceIn(0, last.dwellMs)
    }

    /** The stay on this site is over, however long it took by the clock. */
    @Synchronized fun served(host: String) {
        val site = siteOf(host) ?: return
        loads.lastOrNull()?.takeIf { it.site == site }?.let { loads[loads.lastIndex] = Load(site, it.at, 0) }
    }

    @Synchronized fun pagesOn(host: String): Int = pages[siteOf(host)] ?: 0

    fun capFor(pace: PlacePace): Int? = limitsFor(pace).pageCap

    @Synchronized fun capReached(host: String, pace: PlacePace = PlacePace.NORMAL): Boolean {
        val cap = capFor(pace) ?: return false
        return paced && siteOf(host) !in lifted && pagesOn(host) >= cap
    }

    /** Something was sent or bought on this site, so the task has business there and may go on. */
    @Synchronized fun outwardDone(host: String) { siteOf(host)?.let(lifted::add) }

    @Synchronized fun userAnswered() = pages.clear()

    private fun limitsFor(pace: PlacePace) = if (pace == PlacePace.CAREFUL) careful else limits

    private fun Random.within(range: LongRange) = nextLong(range.first, range.last + 1)

    companion object {
        val Off: PagePacing = PagePacing(null, Limits(), Limits.CAREFUL)

        fun human(random: Random = Random.Default, limits: Limits = Limits(), careful: Limits = Limits.CAREFUL): PagePacing = PagePacing(random, limits, careful)

        /** All hosts of one owner are one site: `m.shop.com` and `www.shop.com` count together. */
        internal fun siteOf(urlOrHost: String): String? {
            // A page without a host, such as about:blank, is a place of its own.
            val host = hostOf(urlOrHost) ?: return urlOrHost.trim().lowercase().ifEmpty { null }
            return UrlHost.registrable(host) ?: host
        }

        internal fun hostOf(urlOrHost: String): String? = UrlHost.of(if ("://" in urlOrHost) urlOrHost else "https://$urlOrHost")
    }
}
