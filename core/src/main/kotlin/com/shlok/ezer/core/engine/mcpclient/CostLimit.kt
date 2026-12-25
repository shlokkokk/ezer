package com.shlok.ezer.core.engine.mcpclient

/** What the tools of one server may cost in this task. Without a [max] everything is allowed. */
internal class CostLimit(private val max: Long?) {
    private var spent = 0L

    /** Takes the estimate before the call. False: it would go over the limit. */
    @Synchronized fun reserve(estimate: Long): Boolean {
        val after = plus(spent, estimate)
        if (max != null && after > max) return false
        spent = after
        return true
    }

    /** The server said what it really cost. An answer without a price leaves the estimate. */
    @Synchronized fun settle(estimate: Long, real: Long) {
        if (real > 0) spent = plus(spent - estimate.coerceAtLeast(0), real)
    }

    private fun plus(a: Long, b: Long): Long = b.coerceAtLeast(0).let { if (a > Long.MAX_VALUE - it) Long.MAX_VALUE else a + it }
}
