package com.shlok.ezer.core.engine.web

import kotlinx.coroutines.delay

/** When a page has finished changing after a step. Never waits longer than its cap. */
object SettlePolicy {
    /**
     * Waits until the page is [quiet] and nothing it asked for is still on its way ([busy]). A page that never rests, as with an animation,
     * costs [quietCapMs]; only a request on its way makes it longer, up to [capMs]. False when that was not enough.
     */
    suspend fun settle(now: () -> Long, quiet: suspend (Long) -> Boolean, busy: () -> Boolean, quietCapMs: Long, capMs: Long, pollMs: Long): Boolean {
        val end = now() + capMs
        while (true) {
            val left = end - now()
            if (left <= 0) return !busy()
            quiet(minOf(quietCapMs, left))
            if (!busy()) return true
            while (busy()) {
                val wait = minOf(pollMs, end - now())
                if (wait <= 0) return false
                delay(wait)
            }
        }
    }

    /**
     * Waits until the text of the page stays the same. [sample] gives its length and a hash, or null when there is nothing to read. An empty
     * page gets more time, because its text may still come.
     */
    suspend fun contentStable(now: () -> Long, sample: suspend () -> Pair<Int, Int>?, intervalMs: Long, stableIntervals: Int, emptyIntervals: Int, capMs: Long): Boolean {
        val end = now() + capMs
        var last = sample() ?: return false
        var same = 0
        while (now() + intervalMs <= end) {
            delay(intervalMs)
            val next = sample() ?: return false
            if (next == last) same++ else same = 0
            last = next
            if (same >= if (next.first == 0) emptyIntervals else stableIntervals) return true
        }
        return false
    }
}
