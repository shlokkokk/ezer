package com.shlok.ezer.core.model.usage

import com.shlok.ezer.core.run.record.RunMetrics

/** How many tokens one task may use. Prices are not known for most providers, tokens always are. */
object TaskLimit {
    val CHOICES = listOf(100_000L, 250_000L, 500_000L, 1_000_000L, 2_000_000L, 5_000_000L)

    /** Null is no limit. A number that cannot be right is no limit either, never a task that ends at once. */
    fun saved(value: Long): Long? = value.takeIf(TokenBudgetLimits::valid)

    /** What tasks usually need, from those that ran before: the middle one and the biggest. */
    data class Usual(val tasks: Int, val middle: Long, val most: Long)

    fun usual(runs: List<RunMetrics>): Usual? {
        val used = runs.takeLast(RECENT).map { (it.allInputTokens ?: it.inputTokens) + (it.allOutputTokens ?: it.outputTokens) }.filter { it > 0 }.sorted()
        return if (used.size < ENOUGH) null else Usual(used.size, used[used.size / 2], used.last())
    }

    private const val RECENT = 30
    private const val ENOUGH = 3
}
