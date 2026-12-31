package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.run.record.RunMetrics
import com.shlok.ezer.core.run.record.RunStats

/** What many runs have in common, for the numbers page and the test report. */
object RunSummary {
    fun of(runs: List<RunMetrics>): RunStats {
        fun sum(of: (RunMetrics) -> Long) = runs.sumOf(of)
        fun average(of: (RunMetrics) -> Long) = if (runs.isEmpty()) 0.0 else sum(of).toDouble() / runs.size
        return RunStats(
            runs = runs.size, succeeded = runs.count { it.succeeded },
            medianTotalMs = median(runs.map { it.totalMs }) ?: 0, medianFirstFeedbackMs = median(runs.mapNotNull { it.firstFeedbackMs }),
            avgModelCalls = average { it.modelCalls.toLong() }, avgTokens = average { it.tokens },
            totalMs = sum { it.totalMs }, modelMs = sum { it.modelMs }, observeMs = sum { it.observeMs }, actMs = sum { it.actMs }, otherMs = sum { it.otherMs },
        )
    }

    /** The middle one, so that one very long run does not count for all. Of two in the middle, what lies between them. */
    fun median(all: List<Long>): Long? {
        if (all.isEmpty()) return null
        val sorted = all.sorted()
        return (sorted[(all.size - 1) / 2] + sorted[all.size / 2]) / 2
    }
}
