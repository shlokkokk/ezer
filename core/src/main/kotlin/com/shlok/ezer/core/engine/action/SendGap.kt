package com.shlok.ezer.core.engine.action

import kotlin.random.Random

/**
 * The time between two sends on the same site, as a person would leave it. The first one never waits. Off without [random].
 * Reading [waitBefore] changes nothing, so a wait that was cut short leaves no trace.
 */
class SendGap(private val random: Random?, private val times: Times = Times(), private val counts: (String) -> Boolean = { true }) {
    data class Times(
        val firstMs: LongRange = 8_000L..20_000L,
        val moreMs: LongRange = 500L..1_000L,
        val mostMs: Long = 30_000L,
        val togetherMs: Long = 30 * 60_000L,
    )

    private class Site(var lastMs: Long, var gapMs: Long)

    private val sites = HashMap<String, Site>()

    val on: Boolean get() = random != null

    /** How long the next send there has to wait still. Time that went by anyway counts. */
    @Synchronized fun waitBefore(site: String, nowMs: Long): Long {
        if (!counts(site)) return 0
        val s = sites[site] ?: return 0
        val gone = nowMs - s.lastMs
        // A clock that was set back must not make the wait longer than the gap.
        return if (gone < 0) s.gapMs else (s.gapMs - gone).coerceAtLeast(0)
    }

    /** A send there went out, or may have. */
    @Synchronized fun sent(site: String, nowMs: Long) {
        val r = random ?: return
        if (!counts(site)) return
        val s = sites[site]
        val together = s != null && nowMs - s.lastMs in 0..times.togetherMs
        val gap = if (s != null && together) s.gapMs + r.within(times.moreMs) else r.within(times.firstMs)
        sites[site] = Site(nowMs, gap.coerceAtMost(times.mostMs))
    }

    private fun Random.within(range: LongRange) = nextLong(range.first, range.last + 1)

    companion object { val Off get() = SendGap(null) }
}
