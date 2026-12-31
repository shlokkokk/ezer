package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.engine.net.UrlHost
import kotlin.random.Random

/**
 * The time a person would leave between two sends in the same place. The first one never waits, and each further one a little longer.
 * Without [random] there are no gaps. Reading [waitBefore] changes nothing, so a wait that was cut short leaves no trace.
 */
class OutwardPacing(private val random: Random?, val limits: Limits = Limits(), private val pacedAt: (String) -> Boolean = { true }) {
    data class Limits(
        val firstGapMs: LongRange = 8_000L..20_000L,
        /** How much longer the shortest and the longest gap get with each send. */
        val perActionMs: Pair<Long, Long> = 500L to 1_000L,
        val maxGapMs: Long = 30_000L,
        /** What lies longer back is forgotten. */
        val windowMs: Long = 30 * 60_000L,
    )

    private class Sent(val atMs: Long, val gapMs: Long)

    private val places = HashMap<String, ArrayDeque<Sent>>()
    val paced: Boolean get() = random != null

    /** Those still remembered at [nowMs]. */
    private fun recent(place: String, nowMs: Long): ArrayDeque<Sent>? = places[place]?.also { sent ->
        while (sent.isNotEmpty() && nowMs - sent.first().atMs > limits.windowMs) sent.removeFirst()
    }

    /** How long the next send there still has to wait. Time that went by anyway counts. */
    @Synchronized fun waitBefore(place: String, nowMs: Long): Long {
        if (random == null || !pacedAt(place)) return 0
        val last = recent(place, nowMs)?.lastOrNull() ?: return 0
        // A clock that was set back must not make the wait longer than the longest gap.
        return (last.gapMs - (nowMs - last.atMs)).coerceIn(0, limits.maxGapMs)
    }

    /** A send there went out, or may have. */
    @Synchronized fun noteDone(place: String, nowMs: Long) {
        val dice = random ?: return
        if (!pacedAt(place)) return
        val sent = recent(place, nowMs) ?: ArrayDeque<Sent>().also { places[place] = it }
        val more = sent.size
        val shortest = (limits.firstGapMs.first + more * limits.perActionMs.first).coerceAtMost(limits.maxGapMs)
        val longest = (limits.firstGapMs.last + more * limits.perActionMs.second).coerceAtMost(limits.maxGapMs)
        sent.addLast(Sent(nowMs, if (shortest < longest) dice.nextLong(shortest, longest + 1) else longest))
    }

    companion object {
        val Off = OutwardPacing(null)

        fun human(random: Random = Random.Default, limits: Limits = Limits(), pacedAt: (String) -> Boolean = { true }) = OutwardPacing(random, limits, pacedAt)

        /** The app, or for a page the site it belongs to. */
        fun siteOf(place: String?, web: Boolean): String? {
            val name = place?.lowercase()?.ifBlank { null } ?: return null
            return if (web) UrlHost.registrable(name) ?: name else name
        }
    }
}
