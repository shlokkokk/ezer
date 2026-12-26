@file:OptIn(ExperimentalSerializationApi::class)

package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.model.usage.TaskCost
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

@Serializable
data class RunMetrics(
    val runId: String = "",
    val goal: String = "",
    val startedAtMs: Long = 0,
    val totalMs: Long = 0,
    val ended: Boolean = false,
    val firstFeedbackMs: Long? = null,
    val modelCalls: Int = 0,
    val lightCalls: Int = 0,
    val callsWithoutUsage: Int = 0,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cachedTokens: Long = 0,
    val allCalls: Int? = null,
    val allHttpCalls: Int? = null,
    val allInputTokens: Long? = null,
    val allOutputTokens: Long? = null,
    val modelMs: Long = 0,
    val retryWaitMs: Long = 0,
    val observeMs: Long = 0,
    val actMs: Long = 0,
    val uiWaitMs: Long = 0,
    val settleMs: Long = 0,
    val typeMs: Long = 0,
    val paceMs: Long = 0,
    val readMs: Long = 0,
    val shotMs: Long = 0,
    val ocrMs: Long = 0,
    val gestureMs: Long = 0,
    val observeCalls: Int = 0,
    val actCalls: Int = 0,
    val steps: Int = 0,
    val outcome: String = UNFINISHED,
    val failKind: String? = null,
    val judged: String? = null,
    @JsonNames("deepSeekCost")
    val cost: TaskCost? = null,
) {
    val otherMs: Long
        get() = (totalMs - modelMs - observeMs - actMs - uiWaitMs).coerceAtLeast(0)

    val tokens: Long
        get() = inputTokens + outputTokens

    val succeeded: Boolean
        get() = outcome == "succeeded"

    class Builder(private val runId: String = "") {
        private var goal = ""
        private var startedAtMs = 0L
        private var lastAtMs = 0L
        private var ended = false
        private var firstFeedbackMs: Long? = null
        private var modelCalls = 0
        private var lightCalls = 0
        private var callsWithoutUsage = 0
        private var inputTokens = 0L
        private var outputTokens = 0L
        private var cachedTokens = 0L
        private var allCalls: Int? = null
        private var allHttpCalls: Int? = null
        private var allInputTokens: Long? = null
        private var allOutputTokens: Long? = null
        private var modelMs = 0L
        private var retryWaitMs = 0L
        private var observeMs = 0L
        private var actMs = 0L
        private var uiWaitMs = 0L
        private var timingSum = StepTiming()
        private var observeCalls = 0
        private var actCalls = 0
        private var steps = 0
        private var outcome = UNFINISHED
        private var failKind: String? = null
        private var judged: String? = null
        private var cost: TaskCost? = null

        fun add(event: RunEvent) {
            if (event.atMs > lastAtMs) lastAtMs = event.atMs
            when (event) {
                is RunEvent.TaskStarted -> {
                    startedAtMs = event.atMs
                    goal = event.goal.take(GOAL_MAX)
                }
                is RunEvent.ModelReply -> {
                    modelCalls++
                    if (event.role == "light") lightCalls++
                    if (event.inputTokens == null && event.outputTokens == null) {
                        callsWithoutUsage++
                    } else {
                        inputTokens += event.inputTokens ?: 0
                        outputTokens += event.outputTokens ?: 0
                        cachedTokens += event.cachedTokens ?: 0
                    }
                    modelMs += event.latencyMs.coerceAtLeast(0)
                    retryWaitMs += event.retryWaitMs.coerceAtLeast(0)
                    if (event.step > steps) steps = event.step
                    if (firstFeedbackMs == null && startedAtMs > 0) {
                        firstFeedbackMs = (event.atMs - startedAtMs).coerceAtLeast(0)
                    }
                }
                is RunEvent.ToolResult -> {
                    if (event.step > steps) steps = event.step
                    val isObserve = event.tool in OBSERVE_TOOLS
                    if (isObserve) {
                        observeCalls++
                        observeMs += event.durationMs.coerceAtLeast(0)
                    } else {
                        actCalls++
                        actMs += event.durationMs.coerceAtLeast(0)
                    }
                    uiWaitMs += event.waitMs.coerceAtLeast(0)
                    if (event.timing != null) {
                        timingSum += event.timing
                    }
                }
                is RunEvent.ModelCalls -> {
                    allCalls = event.calls
                    allHttpCalls = event.httpCalls
                    allInputTokens = event.inputTokens
                    allOutputTokens = event.outputTokens
                    cost = event.cost
                }
                is RunEvent.TaskEnded -> {
                    ended = true
                    outcome = event.outcome
                    failKind = event.kind
                }
                is RunEvent.OutcomeJudged -> {
                    judged = event.outcome
                }
                else -> Unit
            }
        }

        fun build(): RunMetrics = RunMetrics(
            runId = runId,
            goal = goal,
            startedAtMs = startedAtMs,
            totalMs = if (startedAtMs > 0 && lastAtMs >= startedAtMs) lastAtMs - startedAtMs else 0L,
            ended = ended,
            firstFeedbackMs = firstFeedbackMs,
            modelCalls = modelCalls,
            lightCalls = lightCalls,
            callsWithoutUsage = callsWithoutUsage,
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            cachedTokens = cachedTokens,
            allCalls = allCalls,
            allHttpCalls = allHttpCalls,
            allInputTokens = allInputTokens,
            allOutputTokens = allOutputTokens,
            modelMs = modelMs,
            retryWaitMs = retryWaitMs,
            observeMs = observeMs,
            actMs = actMs,
            uiWaitMs = uiWaitMs,
            settleMs = timingSum.settleMs,
            typeMs = timingSum.typeMs,
            paceMs = timingSum.paceMs,
            readMs = timingSum.readMs,
            shotMs = timingSum.shotMs,
            ocrMs = timingSum.ocrMs,
            gestureMs = timingSum.gestureMs,
            observeCalls = observeCalls,
            actCalls = actCalls,
            steps = steps,
            outcome = outcome,
            failKind = failKind,
            judged = judged,
            cost = cost,
        )
    }

    companion object {
        const val UNFINISHED: String = "unfinished"
        const val GOAL_MAX: Int = 200
        private val OBSERVE_TOOLS = setOf("observe", "list_elements", "read_page", "screenshot")
    }
}

data class RunStats(
    val runs: Int,
    val succeeded: Int,
    val medianTotalMs: Long,
    val medianFirstFeedbackMs: Long?,
    val avgModelCalls: Double,
    val avgTokens: Double,
    val totalMs: Long,
    val modelMs: Long,
    val observeMs: Long,
    val actMs: Long,
    val otherMs: Long,
) {
    val successRate: Double
        get() = if (runs == 0) 0.0 else succeeded.toDouble() / runs

    companion object {
        fun median(xs: List<Long>): Long? {
            if (xs.isEmpty()) return null
            val sorted = xs.sorted()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
        }

        fun of(runs: List<RunMetrics>): RunStats {
            if (runs.isEmpty()) {
                return RunStats(0, 0, 0L, null, 0.0, 0.0, 0L, 0L, 0L, 0L, 0L)
            }
            return RunStats(
                runs = runs.size,
                succeeded = runs.count { it.succeeded },
                medianTotalMs = median(runs.map { it.totalMs }) ?: 0L,
                medianFirstFeedbackMs = median(runs.mapNotNull { it.firstFeedbackMs }),
                avgModelCalls = runs.map { it.modelCalls }.average(),
                avgTokens = runs.map { it.tokens }.average(),
                totalMs = runs.sumOf { it.totalMs },
                modelMs = runs.sumOf { it.modelMs },
                observeMs = runs.sumOf { it.observeMs },
                actMs = runs.sumOf { it.actMs },
                otherMs = runs.sumOf { it.otherMs },
            )
        }
    }
}
