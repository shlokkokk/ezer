package com.shlok.ezer.core.run.record

import com.shlok.ezer.core.engine.run.record.RunMetricsStore
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** One week of tasks. [stopped] by the user is no failure, so it is not part of [rate]. */
data class TaskWeek(val from: LocalDate, val done: Int, val failed: Int, val stopped: Int, val ms: Long, val tokens: Long) {
    val rate: Double? get() = (done + failed).takeIf { it > 0 }?.let { done.toDouble() / it }
}

/** [since]: the first day that is known at all. [cut]: older tasks were already dropped, so the first week may be missing some. */
data class TaskWeeks(val weeks: List<TaskWeek>, val since: LocalDate, val cut: Boolean) {
    companion object {
        const val SHOWN = 8

        /** The newest week first, without holes: a week with no task says so. Previews did nothing, so they are not counted. */
        fun of(runs: List<RunMetrics>, today: LocalDate, zone: ZoneId, firstDay: DayOfWeek, kept: Int = RunMetricsStore.DEFAULT_KEEP): TaskWeeks? {
            fun day(m: RunMetrics) = Instant.ofEpochMilli(m.startedAtMs).atZone(zone).toLocalDate()
            fun week(d: LocalDate) = d.with(TemporalAdjusters.previousOrSame(firstDay))
            // A day after today comes from a clock that was wrong.
            val known = runs.filter { it.startedAtMs > 0 && !day(it).isAfter(today) }
            val since = known.minOfOrNull(::day) ?: return null
            val byWeek = known.filter { it.outcome != PREVIEW && it.judged != PREVIEW }.groupBy { week(day(it)) }
            val weeks = generateSequence(week(today)) { it.minusWeeks(1) }.takeWhile { !it.isBefore(week(since)) }.take(SHOWN).map { from ->
                val tasks = byWeek[from].orEmpty()
                val stopped = tasks.count { it.outcome == CANCELLED }
                val done = tasks.count { it.outcome != CANCELLED && it.succeeded }
                TaskWeek(from, done, tasks.size - stopped - done, stopped, tasks.sumOf { it.totalMs.coerceAtLeast(0) },
                    tasks.sumOf { (it.allInputTokens ?: it.inputTokens) + (it.allOutputTokens ?: it.outputTokens) })
            }
            return TaskWeeks(weeks.toList(), since, runs.size >= kept)
        }

        private const val PREVIEW = "preview"
        private const val CANCELLED = "cancelled"
    }
}
