package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunMetrics
import com.shlok.ezer.core.run.record.StepTiming

/** Adds up a run while it is written, so nobody has to read the whole record again for its times and tokens. */
class RunMeter(private val runId: String = "") {
    /** One tool call. [source]: who made it, the model itself or a call around it. */
    private class Work(val step: Int, val source: String, val callId: String?, val tookMs: Long, val waitedMs: Long) {
        val inside get() = source in INSIDE
        fun holds(other: Work) = other.inside && other.step == step &&
            (callId.isNullOrEmpty() || other.callId.isNullOrEmpty() || '.' !in other.callId || other.callId.startsWith("$callId."))
    }

    /** Which call was looking and which was acting is told in an event of its own. */
    private data class Name(val source: String, val step: Int, val callId: String?)

    private var told = RunMetrics(runId = runId)
    private var startedAt: Long? = null
    private var latestAt = 0L
    private var firstSignAt: Long? = null
    private var end: RunEvent.TaskEnded? = null
    private val work = mutableListOf<Work>()
    private val kinds = HashMap<Name, String>()
    private var parts = StepTiming()

    fun add(event: RunEvent) {
        latestAt = maxOf(latestAt, event.atMs)
        when (event) {
            is RunEvent.TaskStarted -> if (startedAt == null) {
                startedAt = event.atMs
                told = told.copy(goal = event.goal.take(RunMetrics.GOAL_MAX))
            }
            is RunEvent.ModelReply -> reply(event)
            is RunEvent.ToolResult -> {
                work += Work(event.step, event.source, event.callId, event.durationMs.coerceAtLeast(0), event.waitMs.coerceAtLeast(0))
                event.timing?.let { parts = parts.plus(it) }
            }
            is RunEvent.Activity -> {
                kinds[Name(event.source, event.step, event.callId)] = event.kind
                sign(event.atMs)
            }
            is RunEvent.TaskEnded -> if (end == null) end = event
            is RunEvent.ModelCalls -> told = told.copy(
                allCalls = event.calls, allHttpCalls = event.httpCalls,
                allInputTokens = event.inputTokens, allOutputTokens = event.outputTokens, cost = event.cost,
            )
            is RunEvent.OutcomeJudged -> told = told.copy(judged = event.outcome)
            else -> Unit
        }
    }

    /** Null as long as the run has not begun. */
    fun metrics(): RunMetrics? {
        val from = startedAt ?: return null
        val outer = work.filterNot { it.inside }
        val (looking, acting) = outer.map(::split).let { all -> all.sumOf { it.first } to all.sumOf { it.second } }
        val ended = end
        return told.copy(
            startedAtMs = from,
            totalMs = ((ended?.atMs ?: latestAt) - from).coerceAtLeast(0),
            ended = ended != null,
            outcome = ended?.outcome ?: RunMetrics.UNFINISHED,
            failKind = ended?.kind,
            firstFeedbackMs = firstSignAt?.let { (it - from).coerceAtLeast(0) },
            observeMs = looking,
            actMs = acting,
            uiWaitMs = outer.sumOf { it.waitedMs },
            observeCalls = kinds.values.count { it == LOOKING },
            actCalls = kinds.values.count { it == ACTING },
            settleMs = parts.settleMs, typeMs = parts.typeMs, paceMs = parts.paceMs,
            readMs = parts.readMs, shotMs = parts.shotMs, ocrMs = parts.ocrMs, gestureMs = parts.gestureMs,
        )
    }

    private fun reply(event: RunEvent.ModelReply) {
        told = told.copy(
            modelCalls = told.modelCalls + 1,
            lightCalls = told.lightCalls + if (event.acted && event.role != SMALL_MODEL) 0 else 1,
            callsWithoutUsage = told.callsWithoutUsage + if (event.inputTokens == null && event.outputTokens == null) 1 else 0,
            inputTokens = told.inputTokens + (event.inputTokens ?: 0),
            outputTokens = told.outputTokens + (event.outputTokens ?: 0),
            cachedTokens = told.cachedTokens + (event.cachedTokens ?: 0),
            modelMs = told.modelMs + event.latencyMs.coerceAtLeast(0),
            retryWaitMs = told.retryWaitMs + event.retryWaitMs.coerceAtLeast(0),
            steps = if (event.acted) maxOf(told.steps, event.step) else told.steps,
        )
        if (event.acted) sign(event.repliedAtMs ?: event.atMs)
    }

    /** The user saw something. */
    private fun sign(at: Long) {
        firstSignAt = minOf(firstSignAt ?: at, at)
    }

    /** The time of one call spent looking and spent acting. Waiting for the screen is neither, it is counted on its own. */
    private fun split(call: Work): Pair<Long, Long> {
        val kind = kindOf(call)
        if (kind == LOOKING) return call.tookMs to 0
        val within = work.filter(call::holds)
        if (kind == null && within.isEmpty()) return 0L to 0L
        val looking = within.filter { kindOf(it) == LOOKING }.sumOf { it.tookMs }.coerceAtMost(call.tookMs)
        return looking to (call.tookMs - looking - call.waitedMs).coerceAtLeast(0)
    }

    private fun kindOf(call: Work) = kinds[Name(call.source, call.step, call.callId)]

    companion object {
        private const val LOOKING = "observe"
        private const val ACTING = "act"
        private const val SMALL_MODEL = "light"
        private val INSIDE = setOf("batch", "script")

        fun of(events: List<RunEvent>, runId: String = ""): RunMetrics? = RunMeter(runId).apply { events.forEach(::add) }.metrics()
    }
}
