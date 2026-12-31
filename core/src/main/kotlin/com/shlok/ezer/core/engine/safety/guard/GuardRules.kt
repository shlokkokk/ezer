package com.shlok.ezer.core.engine.safety.guard

import com.shlok.ezer.core.safety.guard.Severity

/** From how many repeats on the model is warned and the task ended. The later rungs grow with the number of steps a task may take. */
internal object GuardRules {
    data class Rung(val threshold: Int, val severity: Severity)

    const val DEFAULT_BUDGET = 60
    val NO_EFFECT_LADDER = listOf(3, 6, 9, 12)
    val REREAD_LADDER = listOf(5, 8, 12)
    val FAILURE_LADDER = listOf(2, 4, 8)
    val UNRECOVERABLE_LADDER = listOf(1, 3)

    /** From here on a failure notice also names other ways to go on. */
    const val FAILURE_WAYS_OUT = 4
    const val MAX_CYCLE = 3

    fun sameStateLadder(budget: Int?) = listOf(3, 6, lateStop(budget, 4, 10))
    fun cycleLadder(budget: Int?) = listOf(3, 4, lateStop(budget, 5, 6))
    fun noNewStateLadder(budget: Int?) = listOf(8, 16, lateStop(budget, 2, 24))

    fun lateStop(budget: Int?, divisor: Int, floor: Int): Int = ((budget ?: DEFAULT_BUDGET) / divisor).coerceAtLeast(floor)

    /** The highest rung [count] has reached, unless it was already announced. Only the last one ends a task. */
    fun climb(count: Int, ladder: List<Int>, warnedAt: Int, canStop: Boolean): Rung? = ladder.lastOrNull { it <= count }?.takeIf { it > warnedAt }
        ?.let { Rung(it, if (canStop && it == ladder.last()) Severity.Stop else Severity.Warn) }

    /** [length] screens in a row that follow each other in a circle of [period]. */
    data class Cycle(val period: Int, val length: Int) {
        val rounds: Int get() = length / period
    }

    fun cycle(trail: List<Long>): Cycle? = (2..MAX_CYCLE).mapNotNull { period ->
        val back = trail.asReversed()
        if (back.size <= period || back.take(period).distinct().size < period) return@mapNotNull null
        val repeats = (period until back.size).takeWhile { back[it] == back[it - period] }.size
        Cycle(period, period + repeats).takeIf { repeats > 0 }
    }.maxByOrNull { it.length }

    fun failures(consecutive: Int, unrecoverable: Int): Severity? {
        fun reaches(rung: (List<Int>) -> Int) = consecutive >= rung(FAILURE_LADDER) || unrecoverable >= rung(UNRECOVERABLE_LADDER)
        return if (reaches { it.last() }) Severity.Stop else if (reaches { it.first() }) Severity.Warn else null
    }
}
