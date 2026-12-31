package com.shlok.ezer.task.ui

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunMetrics
import com.shlok.ezer.core.engine.run.record.RunMeter
import com.shlok.ezer.core.safety.guard.GuardCode
import com.shlok.ezer.i18n.TaskStatusCopy
import com.shlok.ezer.i18n.TaskUiCopy
import com.shlok.ezer.i18n.ToolLabels
import com.shlok.ezer.record.RunRecordStore
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.task
import com.shlok.ezer.ui.components.TileTone
import java.io.File
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

enum class TagTone { Ok, Warn, Bad }

data class Tag(val text: String, val tone: TagTone)

data class TimelineActivity(
    val kind: String,
    val label: String,
    val target: String?,
    val effect: String?,
    val count: Int = 1,
    val obsIds: List<Int> = emptyList(),
)

data class StepTiming(
    val modelMs: Long? = null,
    val toolMs: Long? = null,
    val retryMs: Long = 0,
) {
    val totalMs: Long? get() = if (modelMs != null && toolMs != null) modelMs + toolMs else null
}

data class TimelineStep(
    val step: Int,
    val said: String,
    val tool: String?,
    val detail: String?,
    val result: String?,
    val tags: List<Tag>,
    val screenshotId: Int?,
    val activities: List<TimelineActivity> = emptyList(),
    val timing: StepTiming = StepTiming(),
    
    val targetName: String? = null,
    val failed: Boolean = false,
)

data class TimelineHeader(
    val goal: String,
    val criteria: List<String>,
    val outcome: String,
    
    val outcomeTone: TileTone = TileTone.Neutral,
    
    val running: Boolean = false,
    val verdict: String,
    val duration: String?,
    val modelCalls: Int,
    
    val stepLimit: Int? = null,
    
    val persona: String? = null,
    
    val stepsUsed: Int = 0,
    
    val tokensUsed: Long = 0,
    val usedMemory: List<String> = emptyList(),
    
    val metrics: RunMetrics? = null,
    val confirmedIds: Set<Int>? = null,
)

/** Which pages about a finished run have something to show. All false while it is still running. */
data class TimelinePages(val report: Boolean = false, val replay: Boolean = false, val sources: Boolean = false)

sealed interface TimelineUi {
    data object Loading : TimelineUi
    
    data object Expired : TimelineUi
    data class Ready(
        val header: TimelineHeader, val steps: List<TimelineStep>, val pages: TimelinePages = TimelinePages(),
    ) : TimelineUi

    companion object {
        val EXPIRED_TEXT: String get() = S.task.timelineExpired
    }
}

class RunTimelineViewModel(
    private val store: RunRecordStore, val runId: String,
    private val toolLabels: ToolLabels = ToolLabels(),
    private val resolveMemory: (List<String>) -> List<String> = { emptyList() },
    
    private val alive: (runId: String) -> Boolean = { false },
) {
    fun load(): TimelineUi {
        val summary = store.list().firstOrNull { it.id == runId }
        val events = store.events(runId)
        if (summary == null && events.isEmpty()) return TimelineUi.Expired
        val started = events.filterIsInstance<RunEvent.TaskStarted>().firstOrNull()
        val ended = events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull()
        val startMs = summary?.startedAtMs ?: events.first().atMs
        val endMs = summary?.endedAtMs ?: ended?.atMs
        val metrics = RunMeter.of(events, runId)
        val criteriaEvents = events.filterIsInstance<RunEvent.Criteria>()
        val goals = criteriaEvents.lastOrNull { it.confirmedIds != null }
        val header = TimelineHeader(
            goal = summary?.goal ?: started?.goal.orEmpty(),
            criteria = goals?.criteria ?: summary?.criteria?.takeIf { it.isNotEmpty() } ?: criteriaEvents.lastOrNull()?.criteria.orEmpty(),
            confirmedIds = goals?.confirmedIds,
            outcome = outcomeLabel(summary?.outcome ?: ended?.outcome,
                summary?.judged ?: events.filterIsInstance<RunEvent.OutcomeJudged>().lastOrNull()?.outcome),
            outcomeTone = outcomeTone(summary?.outcome ?: ended?.outcome,
                summary?.judged ?: events.filterIsInstance<RunEvent.OutcomeJudged>().lastOrNull()?.outcome,
                running = ended == null && summary?.endedAtMs == null && alive(runId)),
            running = ended == null && summary?.endedAtMs == null && alive(runId),
            verdict = verdictLabel(summary?.verdict ?: events.filterIsInstance<RunEvent.Verifier>().lastOrNull()?.verdict),
            duration = endMs?.let { duration(it - startMs) },
            modelCalls = events.count { it is RunEvent.ModelReply },
            stepLimit = started?.stepLimit,
            persona = events.filterIsInstance<RunEvent.State>().lastOrNull { it.name == "persona" }?.detail,
            stepsUsed = metrics?.steps?.let { n -> started?.stepLimit?.let { minOf(n, it) } ?: n } ?: 0,
            tokensUsed = metrics?.let { m ->
                if (m.allInputTokens != null || m.allOutputTokens != null) (m.allInputTokens ?: 0) + (m.allOutputTokens ?: 0) else m.tokens
            } ?: 0,
            usedMemory = resolveMemory(events.filterIsInstance<RunEvent.MemoryUsed>().lastOrNull()?.ids.orEmpty()),
            metrics = metrics,
        )
        return TimelineUi.Ready(header, steps(events, toolLabels::label), if (header.running) TimelinePages() else pages(events))
    }

    private fun pages(events: List<RunEvent>) = TimelinePages(
        report = true,
        replay = TaskReportViewModel.playbackSteps(events).any { step ->
            step.frames.any { frame -> screen(frame.screenshotId)?.length()?.let { it > 0 } == true }
        },
        sources = events.filterIsInstance<RunEvent.Sources>().lastOrNull()?.items.orEmpty().isNotEmpty(),
    )

    fun screen(screenshotId: Int): File? = store.screen(runId, screenshotId)

    fun usageLog(): String = store.usageLog(runId)

    
    fun exportRecord(staging: File, out: java.io.OutputStream, logs: List<File>, crashes: List<File>) =
        com.shlok.ezer.task.RunRecordZip.write(store, runId, staging, out, logs, crashes)

    companion object {
        const val SAID_MAX = 80

        
        internal fun steps(events: List<RunEvent>, toolLabel: (String) -> String = { it }): List<TimelineStep> {
            val rows = LinkedHashMap<Int, TimelineStep>()
            val modelTimes = mutableMapOf<Int, Long>()
            val retryTimes = mutableMapOf<Int, Long>()
            val toolTimes = mutableMapOf<Int, MutableList<RunEvent.ToolResult>>()
            var current: Int? = null
            fun at(step: Int) = rows.getOrPut(step) { TimelineStep(step, "", null, null, null, emptyList(), null) }.also { current = step }
            fun tag(t: Tag) { current?.let { s -> rows[s] = rows.getValue(s).let { it.copy(tags = it.tags + t) } } }
            for (e in events) when (e) {
                is RunEvent.ModelReply -> {
                    val elapsed = e.latencyMs.coerceAtLeast(0) + e.retryWaitMs.coerceAtLeast(0)
                    if (elapsed > 0) modelTimes[e.step] = modelTimes.getOrDefault(e.step, 0) + elapsed
                    if (e.retryWaitMs > 0) retryTimes[e.step] = retryTimes.getOrDefault(e.step, 0) + e.retryWaitMs
                    if (e.acted) {
                        val row = at(e.step)
                        val said = listOf(row.said, e.text.trim()).filter { it.isNotEmpty() }.joinToString(" ")
                        rows[e.step] = row.copy(
                            said = said,
                            tool = e.tool?.let(toolLabel) ?: row.tool,
                            detail = e.argsJson?.let(::detailOf) ?: row.detail,
                        )
                    }
                }
                is RunEvent.ToolResult -> {
                    toolTimes.getOrPut(e.step) { mutableListOf() } += e
                    val row = at(e.step)
                    rows[e.step] = row.copy(
                        result = resultLabel(e.resultJson, e.changed),
                        failed = countsAsFailure(e.resultJson),
                        tags = row.tags + guardTags(e.resultJson),
                        screenshotId = row.screenshotId ?: e.screenshotId,
                    )
                }
                is RunEvent.Media -> at(e.step).let { rows[e.step] = it.copy(screenshotId = it.screenshotId ?: e.mediaId) }
                is RunEvent.ActionTarget -> {
                    val row = at(e.step)
                    val name = e.target?.name?.trim()?.takeIf { it.isNotEmpty() }
                    if (name != null && row.targetName == null) rows[e.step] = row.copy(targetName = name)
                }
                is RunEvent.Activity -> {
                    val row = at(e.step)
                    val mcp = e.mcpConnector?.let(TaskStatusCopy::calledMcp)
                    val next = TimelineActivity(if (mcp != null) "mcp" else e.kind, mcp ?: toolLabel(e.label), e.target, e.effect, obsIds = e.obsIds)
                    val last = row.activities.lastOrNull()
                    val activities = if (next.kind == "observe" && last?.kind == "observe" && last.target == e.target) {
                        row.activities.dropLast(1) + last.copy(count = last.count + 1, obsIds = (last.obsIds + e.obsIds).distinct())
                    } else row.activities + next
                    rows[e.step] = row.copy(activities = activities)
                }
                is RunEvent.Verifier -> tag(verifierTag(e.verdict))
                is RunEvent.Confirmation -> tag(
                    when (e.decision) {
                        "approved", "approved_for_task" -> Tag(S.task.tagApproved, TagTone.Ok)
                        com.shlok.ezer.core.engine.action.PREVIEWED -> Tag(S.task.outcomePreview, TagTone.Warn)
                        "declined", "declined_before" -> Tag(S.task.tagDeclined, TagTone.Bad)
                        else -> Tag(S.task.tagNeedsOk, TagTone.Warn)
                    },
                )
                is RunEvent.Takeover -> tag(Tag(S.task.tagTakeover, TagTone.Warn))
                is RunEvent.Barrier -> tag(Tag(S.task.tagBarrier, TagTone.Warn))
                else -> Unit
            }
            return rows.values.map { row ->
                val results = toolTimes[row.step].orEmpty()
                val outer = results.filter { it.source == "model" && it.durationMs > 0 }
                val measured = (outer.ifEmpty { results.filter { it.durationMs > 0 } }).sumOf { it.durationMs }
                row.copy(
                    said = row.said,
                    timing = StepTiming(modelTimes[row.step], measured.takeIf { it > 0 }, retryTimes[row.step] ?: 0),
                )
            }
        }

        
        internal fun actionLabel(tool: String?, target: String?, detail: String?, appName: String? = null): String {
            val name = target?.takeIf { it.isNotBlank() } ?: appName?.takeIf { it.isNotBlank() }
            return when {
                tool != null && name != null -> "$tool · $name"
                tool != null && detail != null && !detail.startsWith("@") -> "$tool · $detail"
                tool != null -> tool
                else -> detail.orEmpty()
            }
        }

        internal fun timingLabel(t: StepTiming): String {
            if (t.modelMs == null && t.toolMs == null) return S.task.timingUnrecorded
            return buildList {
                t.totalMs?.let { add(S.task.timingTotal(time = shortDuration(it))) }
                t.modelMs?.let { add(S.task.timingModel(time = shortDuration(it))) }
                t.toolMs?.let { add(S.task.timingTool(time = shortDuration(it))) }
                if (t.retryMs > 0) add(S.task.timingRetry(time = shortDuration(t.retryMs)))
            }.joinToString(" · ")
        }

        private fun shortDuration(ms: Long): String = when {
            ms < 1_000 -> S.task.durationMs(milliseconds = ms)
            ms < 60_000 -> S.task.durationSecondsDecimal(seconds = "%.1f".format(java.util.Locale.ROOT, ms / 1_000.0))
            else -> duration(ms)
        }

        private fun clipSaid(s: String) = if (s.length <= SAID_MAX) s else s.takeWhole(SAID_MAX) + "…"

        private val DETAIL_KEYS = listOf("text", "package", "query", "key", "direction", "ref", "answer", "reason")

        private fun detailOf(argsJson: String): String? {
            val o = parse(argsJson) ?: return null
            return DETAIL_KEYS.firstNotNullOfOrNull { k -> (o[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } }?.let(::clipSaid)
        }

        private val NOT_OK = Regex(""""ok"\s*:\s*false""")
        private val NOT_COUNTED = Regex(""""counts_as_failure"\s*:\s*false""")
        private val ERROR = Regex(""""error"\s*:\s*"([a-z_]+)"""")

        /** Replay reuses the same error label after matching results to the actual call; it never guesses the failure from turns or the model plan. */
        internal fun failureLabel(json: String): String? {
            val parsed = parse(json)
            if (parsed != null && parsed["ok"] != JsonPrimitive(false)) return null
            if (parsed == null && !NOT_OK.containsMatchIn(json)) return null
            val code = (parsed?.get("error") as? JsonPrimitive)?.contentOrNull
                ?: ERROR.find(json)?.groupValues?.get(1)
            val message = (parsed?.get("message") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            val reason = ERROR_LABELS[code] ?: message?.let { com.shlok.ezer.core.engine.run.record.Redactor.text(it).takeWhole(240) }
                ?: code?.takeIf { it.isNotBlank() }?.take(100)
            return reason?.let { S.task.resultErrorDetail(reason = it) }
        }

        private fun countsAsFailure(json: String): Boolean = NOT_OK.containsMatchIn(json) &&
            !(NOT_COUNTED.containsMatchIn(json) && TaskUiCopy.declinedLabel(ERROR.find(json)?.groupValues?.get(1)) != null)

        private fun resultLabel(json: String, changed: Boolean?): String = when {
            // A write declined by policy and marked as not counting as failure (memory writes) is not an error: report the decline and reason only.
            // The same error code from other tools (saving skills, editing profile) still counts as a failure.
            NOT_OK.containsMatchIn(json) -> ERROR.find(json)?.groupValues?.get(1).let { code ->
                TaskUiCopy.declinedLabel(code)?.takeIf { NOT_COUNTED.containsMatchIn(json) }
                    ?: ERROR_LABELS[code]?.let { S.task.resultErrorDetail(reason = it) } ?: S.task.resultError
            }
            changed == true -> S.platform.resultEffective
            changed == false -> S.platform.resultUnchanged
            else -> S.platform.resultCompleted
        }

        private fun guardTags(json: String): List<Tag> = guardObjects(json).mapNotNull { o ->
            val severity = (o["severity"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val what = GuardCode.of((o["code"] as? JsonPrimitive)?.contentOrNull)?.let { GUARD_LABELS[it] }
            val head = if (severity == "stop") S.task.guardStop else S.task.guardWarn
            Tag(if (what == null) head else S.task.guardWithWhat(action = head, target = what), if (severity == "stop") TagTone.Bad else TagTone.Warn)
        }

        /**
         * Each entry of the result's guard array. Complete JSON is parsed directly; when truncated, complete objects are
         * extracted one by one after `"guard":[` and the partial one at the cut is dropped.
         */
        private fun guardObjects(json: String): List<JsonObject> {
            parse(json)?.let { o -> return (o["guard"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty() }
            val start = GUARD_START.findAll(json).lastOrNull()?.range?.last?.plus(1) ?: return emptyList()
            val out = mutableListOf<JsonObject>()
            var depth = 0
            var inString = false
            var escaped = false
            var from = -1
            for (i in start until json.length) {
                val c = json[i]
                when {
                    escaped -> escaped = false
                    inString -> if (c == '\\') escaped = true else if (c == '"') inString = false
                    c == '"' -> inString = true
                    c == '{' -> { if (depth == 0) from = i; depth++ }
                    c == '}' -> { depth--; if (depth == 0) parse(json.substring(from, i + 1))?.let(out::add) }
                    c == ']' && depth == 0 -> break
                }
            }
            return out
        }

        private val GUARD_START = Regex(""""guard"\s*:\s*\[""")

        private fun parse(s: String): JsonObject? = try {
            Json.parseToJsonElement(s) as? JsonObject
        } catch (e: SerializationException) {
            null
        }

        private val GUARD_LABELS get() = mapOf(
            GuardCode.NoProgress to S.task.guardNoProgress,
            GuardCode.TooManyFailures to S.task.guardFailures,
        )

        private val ERROR_LABELS get() = mapOf(
            "ref_expired" to S.task.errRefExpired,
            "no_app_open" to S.task.errNoApp,
            "invalid_arguments" to S.task.errInvalidArgs,
            "operation_failed" to S.task.errOpFailed,
            "unknown_tool" to S.task.errUnknownTool,
            "protected_content" to S.task.errProtected,
            "confirmation_required" to S.task.errConfirmRequired,
            "confirmation_mismatch" to S.task.errConfirmMismatch,
            "confirmation_declined" to S.task.errConfirmDeclined,
            "action_not_applied" to S.task.errNotApplied,
            "verification_failed" to S.task.verifyFailed,
            "parallel_tool_call_skipped" to S.task.errParallelSkipped,
            "screenshot_unavailable" to S.task.errNoScreenshot,
            "display_capture_unavailable" to S.task.errNoScreenshot,
            "vision_unavailable" to S.task.errVision,
            "payment_requires_takeover" to S.task.errPayment,
            "finish_missing_evidence" to S.task.errNoEvidence,
            "double_click_unsupported" to S.task.errDoubleClick,
            "app_blocked" to S.task.errAppBlocked,
            "app_access_unverified" to S.task.errAppUnverified,
            "app_access_unreadable" to S.task.errAppUnreadable,
            "app_access_protected" to S.task.errAppProtected,
        )

        private fun verifierTag(verdict: String) = when (verdict) {
            "pass" -> Tag(S.design.verifyPassed, TagTone.Ok)
            "fail" -> Tag(S.task.verifyFailed, TagTone.Bad)
            else -> Tag(S.design.verifyUnverified, TagTone.Warn)
        }

        private fun verdictLabel(verdict: String?) = if (verdict == null) S.task.verifyNone else verifierTag(verdict).text

        
        private fun outcomeTone(outcome: String?, judged: String?, running: Boolean): TileTone = when {
            running -> TileTone.Neutral
            outcome == "failed" || outcome == "error" -> TileTone.Bad
            judged == "partial" || judged == "not_possible" -> TileTone.Warn
            outcome == "succeeded" -> TileTone.Ok
            else -> TileTone.Neutral
        }

        
        private fun outcomeLabel(outcome: String?, judged: String?) = when {
            outcome != "succeeded" && outcome != "unverified" -> outcomeLabel(outcome)
            judged == "partial" -> S.task.outcomePartial
            judged == "preview" -> S.task.outcomePreview
            judged == "not_possible" -> S.task.outcomeNotPossible
            else -> outcomeLabel(outcome)
        }

        private fun outcomeLabel(outcome: String?) = when (outcome) {
            "succeeded" -> S.task.outcomeSucceeded
            "unverified" -> S.task.outcomeUnverified
            "failed" -> S.task.outcomeFailed
            "cancelled" -> S.data.steerCancelled
            "error" -> S.task.resultError
            null -> S.task.outcomeUnfinished
            else -> outcome
        }

        internal fun duration(ms: Long): String {
            val s = (ms / 1000).coerceAtLeast(0)
            return if (s < 60) S.task.durationS(seconds = s) else S.task.durationMS(minutes = s / 60, seconds = s % 60)
        }
    }
}
