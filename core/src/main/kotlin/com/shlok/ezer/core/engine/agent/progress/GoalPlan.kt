package com.shlok.ezer.core.engine.agent.progress

import com.shlok.ezer.core.agent.GoalChecklist
import com.shlok.ezer.core.agent.RunProgress
import com.shlok.ezer.core.run.record.RunEvent

internal const val MAX_METRIC_NAME = 80
internal const val MAX_BOUNDARY = 200

/** Something that is counted: 12 of 40 chats, up to a certain date. [part]: reaching the end of it does not end the task. */
internal data class ProgressMetric(val name: String, val done: Int? = null, val total: Int? = null, val boundary: String? = null, val part: Boolean = false) {
    init {
        require(name.isNotBlank() && name.length <= MAX_METRIC_NAME) { "invalid metric.name" }
        require(done == null || done >= 0) { "metric.done must be non-negative" }
        require(total == null || total > 0) { "metric.total must be positive" }
        require(done == null || total == null || done <= total) { "metric.done exceeds total" }
        require(boundary == null || boundary.length <= MAX_BOUNDARY) { "metric.boundary is too long" }
    }

    val reached: Boolean get() = done != null && done == total
    fun event() = RunEvent.Progress(name, done, total, boundary)
    fun state() = RunProgress.Task(name, done, total, boundary)
}

/** What a model reports about a metric. Null: as before. */
internal data class MetricUpdate(val name: String? = null, val done: Int? = null, val total: Int? = null, val boundary: String? = null, val part: Boolean? = null) {
    /** Another name begins another count. */
    fun on(before: ProgressMetric?): ProgressMetric {
        val old = before?.takeIf { name == null || name == it.name }
        return ProgressMetric(
            requireNotNull(name ?: old?.name) { "metric.name is required" }, done ?: old?.done, total ?: old?.total, boundary ?: old?.boundary,
            part ?: old?.part ?: false,
        )
    }
}

internal data class CompletionUpdate(
    val criteria: List<String>? = null, val metric: MetricUpdate? = null, val allCriteriaMet: Boolean? = null, val confirmed: Set<Int> = emptySet(),
)

/** What has to be true at the end, and what of it is confirmed. Goals are numbered from 1 and keep their number. */
internal data class CompletionPlan(
    val criteria: List<String> = emptyList(), val metric: ProgressMetric? = null, val allCriteriaMet: Boolean = false, val confirmedIds: Set<Int> = emptySet(),
) {
    /** With several goals each one has to be confirmed. A model that only says "all done" is not enough. */
    val complete: Boolean get() = when {
        criteria.size > 1 -> confirmedIds.size == criteria.size
        else -> allCriteriaMet || confirmedIds.isNotEmpty() || (metric != null && metric.reached && !metric.part)
    }

    val open: List<IndexedValue<String>> get() = criteria.withIndex().map { IndexedValue(it.index + 1, it.value) }.filter { it.index !in confirmedIds }

    fun state(stale: Boolean): RunProgress.Task? =
        if (criteria.size <= 1) metric?.state()
        else RunProgress.Task("", confirmedIds.size, criteria.size, null, GoalChecklist(criteria, confirmedIds, stale && !complete))

    fun apply(u: CompletionUpdate): CompletionPlan {
        val goals = u.criteria ?: criteria
        require(goals.size >= criteria.size && goals.subList(0, criteria.size) == criteria) { "criteria IDs cannot be removed or reassigned" }
        require(u.confirmed.all { it in 1..goals.size }) { "unknown criterion ID" }
        return CompletionPlan(goals, u.metric?.on(metric) ?: metric, u.allCriteriaMet ?: allCriteriaMet, confirmedIds + u.confirmed)
    }

    fun event(atMs: Long) =
        RunEvent.Criteria(atMs, criteria, emptyList(), progress = metric?.event(), complete = complete, confirmedIds = confirmedIds.takeIf { criteria.size > 1 })
}
