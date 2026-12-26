package com.shlok.ezer.core.engine.safety.guard

import kotlin.math.max

/**
 * Pure ladder and cycle-detection rules for [OperationGuards] (section 4.7).
 */
object GuardRules {
    const val DEFAULT_BUDGET: Int = 60
    const val FAILURE_WAYS_OUT: Int = 3
    const val MAX_CYCLE: Int = 3

    data class Cycle(val period: Int, val length: Int) {
        val rounds: Int get() = if (period <= 0) 0 else length / period
    }

    data class Rung(val threshold: Int, val severity: Severity)

    val NO_EFFECT_LADDER: List<Int> = listOf(3, 6, 9, 12)
    val REREAD_LADDER: List<Int> = listOf(5, 8, 12)
    val FAILURE_LADDER: List<Int> = listOf(2, 4, 8)
    val UNRECOVERABLE_LADDER: List<Int> = listOf(1, 3)

    fun sameStateLadder(stepBudget: Int?): List<Int> =
        listOf(3, 6, lateStop(stepBudget, minStop = 10, divisor = 4))

    fun cycleLadder(stepBudget: Int?): List<Int> =
        listOf(3, 4, lateStop(stepBudget, minStop = 6, divisor = 5))

    fun noNewStateLadder(stepBudget: Int?): List<Int> {
        val budget = stepBudget ?: DEFAULT_BUDGET
        return listOf(8, 16, max(24, budget / 2))
    }

    fun lateStop(stepBudget: Int?, minStop: Int, divisor: Int): Int {
        val budget = stepBudget ?: DEFAULT_BUDGET
        return max(minStop, budget / divisor)
    }

    fun climb(count: Int, ladder: List<Int>, warnedAt: Int, canStop: Boolean): Rung? {
        if (ladder.isEmpty()) return null
        val stopThreshold = ladder.last()
        var hit: Rung? = null
        for (threshold in ladder) {
            if (count >= threshold && threshold > warnedAt) {
                val sev = if (canStop && threshold == stopThreshold) Severity.Stop else Severity.Warn
                hit = Rung(threshold, sev)
            }
        }
        return hit
    }

    fun cycle(history: List<Long>): Cycle? {
        val n = history.size
        if (n < 4) return null
        for (period in 2..MAX_CYCLE) {
            if (n < period * 2) continue
            var len = period
            while (len < n && history[n - 1 - len] == history[n - 1 - (len % period)]) {
                len++
            }
            val rounds = len / period
            if (rounds >= 2) {
                return Cycle(period = period, length = len)
            }
        }
        return null
    }

    fun failures(consecutive: Int, unrecoverable: Int): Severity? = when {
        unrecoverable >= UNRECOVERABLE_LADDER.last() || consecutive >= FAILURE_LADDER.last() -> Severity.Stop
        unrecoverable in UNRECOVERABLE_LADDER || consecutive in FAILURE_LADDER -> Severity.Warn
        else -> null
    }
}
