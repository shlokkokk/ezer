package com.shlok.ezer.core.action

import com.shlok.ezer.core.net.UrlHost
import kotlin.random.Random

class OutwardPacing(
    private val random: Random?,
    val limits: Limits = Limits(),
    
    private val pacedAt: (String) -> Boolean = { true },
) {
    
    data class Limits(
        
        val firstGapMs: LongRange = 8_000L..20_000L,
        
        val perActionMs: Pair<Long, Long> = 500L to 1_000L,
        
        val maxGapMs: Long = 30_000L,
        
        val windowMs: Long = 30 * 60_000L,
    )

    private class Done(val site: String, val atMs: Long, val gapMs: Long)

    private val done = ArrayDeque<Done>()

    
    val paced: Boolean get() = random != null

    
    @Synchronized
    fun waitBefore(site: String, nowMs: Long): Long {
        if (random == null || !pacedAt(site)) return 0
        prune(nowMs)
        val last = done.lastOrNull { it.site == site } ?: return 0
        return (last.gapMs - (nowMs - last.atMs)).coerceIn(0, limits.maxGapMs)
    }

    
    @Synchronized
    fun noteDone(site: String, nowMs: Long) {
        if (random == null || !pacedAt(site)) return
        prune(nowMs)
        val count = done.count { it.site == site } + 1
        done.addLast(Done(site, nowMs, gapAfter(count)))
    }

    
    private fun gapAfter(n: Int): Long {
        val r = random ?: return 0
        val extra = (n - 1).toLong()
        val lo = (limits.firstGapMs.first + extra * limits.perActionMs.first).coerceAtMost(limits.maxGapMs)
        val hi = (limits.firstGapMs.last + extra * limits.perActionMs.second).coerceAtMost(limits.maxGapMs)
        return if (lo >= hi) hi else r.nextLong(lo, hi + 1)
    }

    private fun prune(nowMs: Long) {
        while (done.isNotEmpty() && nowMs - done.first().atMs > limits.windowMs) done.removeFirst()
    }

    companion object {
        
        val Off = OutwardPacing(null)

        
        fun human(random: Random = Random.Default, limits: Limits = Limits(), pacedAt: (String) -> Boolean = { true }) =
            OutwardPacing(random, limits, pacedAt)

        
        fun siteOf(packageName: String?, web: Boolean): String? {
            val p = packageName?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
            return if (web) UrlHost.registrable(p) ?: p else p
        }
    }
}
