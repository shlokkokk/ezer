@file:OptIn(ExperimentalSerializationApi::class)

package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.learn.replay.Anchors
import com.shlok.ezer.core.learn.replay.Selector
import com.shlok.ezer.core.model.usage.TaskCost
import com.shlok.ezer.core.safety.verify.AnswerSource
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

@Serializable
data class PlaybackMark(
    val kind: String,
    val x: Int,
    val y: Int,
    val endX: Int? = null,
    val endY: Int? = null,
    val approximate: Boolean = false,
) {
    fun valid(): Boolean = kind.isNotBlank() && x >= 0 && y >= 0
}

class PlaybackCapture(
    val before: ByteArray,
    val after: ByteArray,
    val mark: PlaybackMark,
)

@Serializable
data class StepTiming(
    val settleMs: Long = 0,
    val typeMs: Long = 0,
    val paceMs: Long = 0,
    val readMs: Long = 0,
    val shotMs: Long = 0,
    val ocrMs: Long = 0,
    val gestureMs: Long = 0,
) {
    val any: Boolean
        get() = settleMs > 0 || typeMs > 0 || paceMs > 0 || readMs > 0 || shotMs > 0 || ocrMs > 0 || gestureMs > 0

    operator fun plus(o: StepTiming): StepTiming = StepTiming(
        settleMs = settleMs + o.settleMs.coerceAtLeast(0),
        typeMs = typeMs + o.typeMs.coerceAtLeast(0),
        paceMs = paceMs + o.paceMs.coerceAtLeast(0),
        readMs = readMs + o.readMs.coerceAtLeast(0),
        shotMs = shotMs + o.shotMs.coerceAtLeast(0),
        ocrMs = ocrMs + o.ocrMs.coerceAtLeast(0),
        gestureMs = gestureMs + o.gestureMs.coerceAtLeast(0),
    )
}

@Serializable
sealed interface RunEvent {
    val atMs: Long

    @Serializable
    data class Progress(
        val name: String,
        val done: Int? = null,
        val total: Int? = null,
        val boundary: String? = null,
    )

    @Serializable
    @SerialName("task_playback")
    data class TaskPlayback(
        override val atMs: Long,
        val step: Int,
        val tool: String,
        val callId: String,
        val beforeId: Int? = null,
        val afterId: Int? = null,
        val mark: PlaybackMark? = null,
        val succeeded: Boolean = true,
        val source: String = "model",
    ) : RunEvent

    @Serializable
    @SerialName("task_started")
    data class TaskStarted(
        override val atMs: Long,
        val goal: String,
        val model: String,
        val origin: String? = null,
        val stepLimit: Int? = null,
        val tokenBudget: Long? = null,
    ) : RunEvent

    @Serializable
    @SerialName("prompt_version")
    data class PromptVersion(
        override val atMs: Long,
        val hash: String,
    ) : RunEvent

    @Serializable
    @SerialName("criteria")
    data class Criteria(
        override val atMs: Long,
        val criteria: List<String>,
        val ambiguities: List<String>,
        val kind: String = "",
        val fallback: Boolean = false,
        val progress: Progress? = null,
        val complete: Boolean = false,
        val confirmedIds: Set<Int>? = null,
    ) : RunEvent

    @Serializable
    @SerialName("model_reply")
    data class ModelReply(
        override val atMs: Long,
        val step: Int,
        val text: String,
        val tool: String? = null,
        val argsJson: String? = null,
        val inputTokens: Int? = null,
        val outputTokens: Int? = null,
        val cachedTokens: Int? = null,
        val latencyMs: Long = 0,
        val model: String? = null,
        val role: String? = null,
        val group: String? = null,
        val retryWaitMs: Long = 0,
        val repliedAtMs: Long? = null,
    ) : RunEvent {
        val acted: Boolean get() = tool != null
    }

    @Serializable
    @SerialName("tool_result")
    data class ToolResult(
        override val atMs: Long,
        val step: Int,
        val tool: String,
        val resultJson: String,
        val changed: Boolean? = null,
        val screenshotId: Int? = null,
        val durationMs: Long = 0,
        val waitMs: Long = 0,
        val source: String = "model",
        val callId: String? = null,
        val timing: StepTiming? = null,
    ) : RunEvent

    @Serializable
    @SerialName("replay")
    data class Replay(
        override val atMs: Long,
        val routeId: String,
        val step: Int,
        val total: Int,
        val matched: Boolean,
        val detail: String,
    ) : RunEvent

    @Serializable
    @SerialName("batch")
    data class Batch(
        override val atMs: Long,
        val step: Int,
        val total: Int,
        val stopped: Boolean,
        val reason: String?,
    ) : RunEvent

    @Serializable
    @SerialName("action_target")
    data class ActionTarget(
        override val atMs: Long,
        val step: Int,
        val tool: String,
        val argsJson: String,
        val target: Selector?,
        val before: Anchors,
        val after: Anchors,
        val effective: Boolean,
        val callId: String? = null,
        val protected: Boolean = false,
        val source: String = "model",
        val incomplete: Boolean = false,
    ) : RunEvent

    @Serializable
    @SerialName("media")
    data class Media(
        override val atMs: Long,
        val mediaId: Int,
        val step: Int,
        val place: String?,
    ) : RunEvent

    @Serializable
    @SerialName("observed")
    data class Observed(
        override val atMs: Long,
        val step: Int,
        val text: String,
        val id: Int = 0,
        val kind: String = ObsKind.Read.wire,
        val source: String? = null,
        val place: Place? = null,
        val title: String? = null,
        val inputs: List<String>? = null,
        val focused: String? = null,
        val untrusted: Boolean = false,
    ) : RunEvent {
        fun observation(): Observation = Observation(
            id = id,
            kind = ObsKind.entries.firstOrNull { it.wire == kind } ?: ObsKind.Read,
            text = text,
            source = source,
            place = place,
            title = title,
            trust = if (untrusted) com.shlok.ezer.core.screen.observation.Trust.Untrusted else com.shlok.ezer.core.screen.observation.Trust.Trusted,
            inputs = inputs?.let { com.shlok.ezer.core.screen.observation.InputHints(it, focused) },
            step = step,
            atMs = atMs,
        )
    }

    @Serializable
    @SerialName("activity")
    data class Activity(
        override val atMs: Long,
        val step: Int,
        val kind: String,
        val label: String,
        val target: String? = null,
        val effect: String? = null,
        val obsIds: List<Int> = emptyList(),
        val source: String = "model",
        val callId: String? = null,
        val title: String? = null,
        val failed: Boolean = false,
        val outward: Boolean = false,
        val mcpConnector: String? = null,
    ) : RunEvent

    @Serializable
    @SerialName("state")
    data class State(
        override val atMs: Long,
        val name: String,
        val detail: String,
    ) : RunEvent {
        companion object {
            const val REPLY_INTERRUPTED: String = "reply_interrupted"
            const val REPLY_FINISHED_BEFORE_STEER: String = "reply_finished_before_steer"
            const val STEER_RECEIVED: String = "steer_received"
            const val PREVIEW: String = "preview"
        }
    }

    @Serializable
    @SerialName("confirmation")
    data class Confirmation(
        override val atMs: Long,
        val action: String,
        val target: String? = null,
        val content: String? = null,
        val amount: String? = null,
        val decision: String? = null,
        val tool: String? = null,
    ) : RunEvent

    @Serializable
    @SerialName("approval")
    data class Approval(
        override val atMs: Long,
        val step: Int,
        val source: String,
        val tool: String,
        val action: String,
        val matched: String,
        val risk: String,
        val payment: Boolean = false,
        val decision: String,
    ) : RunEvent

    @Serializable
    @SerialName("takeover")
    data class Takeover(
        override val atMs: Long,
        val reason: String,
        val outcome: String? = null,
        val durationMs: Long? = null,
        val inputCount: Int? = null,
    ) : RunEvent

    @Serializable
    @SerialName("barrier")
    data class Barrier(
        override val atMs: Long,
        val kind: String,
    ) : RunEvent

    @Serializable
    @SerialName("answer_check")
    data class AnswerCheck(
        override val atMs: Long,
        val step: Int,
        val claims: Int,
        val unmatched: List<String>,
        val outward: Boolean = false,
    ) : RunEvent

    @Serializable
    @SerialName("unconfirmed")
    data class Unconfirmed(
        override val atMs: Long,
        val step: Int,
        val items: List<String>,
    ) : RunEvent

    @Serializable
    @SerialName("sources")
    data class Sources(
        override val atMs: Long,
        val items: List<AnswerSource>,
    ) : RunEvent

    @Serializable
    @SerialName("verifier")
    data class Verifier(
        override val atMs: Long,
        val verdict: String,
        val detailJson: String,
        val step: Int? = null,
    ) : RunEvent

    @Serializable
    @SerialName("memory_used")
    data class MemoryUsed(
        override val atMs: Long,
        val ids: List<String>,
    ) : RunEvent

    @Serializable
    @SerialName("memory_saved")
    data class MemorySaved(
        override val atMs: Long,
        val id: String,
        val kind: String,
        val status: String,
    ) : RunEvent

    @Serializable
    @SerialName("skill_used")
    data class SkillUsed(
        override val atMs: Long,
        val name: String,
        val how: String,
    ) : RunEvent

    @Serializable
    @SerialName("compressed")
    data class Compressed(
        override val atMs: Long,
        val foldedSteps: Int,
    ) : RunEvent

    @Serializable
    @SerialName("task_ended")
    data class TaskEnded(
        override val atMs: Long,
        val outcome: String,
        val answerOrReason: String,
        val kind: String? = null,
    ) : RunEvent

    @Serializable
    @SerialName("model_calls")
    data class ModelCalls(
        override val atMs: Long,
        val calls: Int,
        val unreported: Int,
        val inputTokens: Long,
        val outputTokens: Long,
        val cachedTokens: Long,
        val httpCalls: Int? = null,
        val httpUnreported: Int? = null,
        @JsonNames("deepSeekCost")
        val cost: TaskCost? = null,
    ) : RunEvent

    @Serializable
    @SerialName("outcome")
    data class OutcomeJudged(
        override val atMs: Long,
        val outcome: String,
        val reason: String = "",
        val model: String? = null,
    ) : RunEvent

    companion object {
        const val MAX_FIELD: Int = 2000
        const val MAX_RESULT: Int = 100_000

        fun truncateField(s: String): String =
            if (s.length <= MAX_FIELD) s else s.take(MAX_FIELD) + "…(truncated)"

        fun truncateResult(s: String): String =
            if (s.length <= MAX_RESULT) s else s.take(MAX_RESULT) + "…(truncated, original length ${s.length} chars)"
    }
}

@Serializable
data class RunSummary(
    val id: String,
    val goal: String,
    val model: String = "",
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val outcome: String? = null,
    val answerOrReason: String? = null,
    val criteria: List<String> = emptyList(),
    val verdict: String? = null,
    val judged: String? = null,
    val steps: Int = 0,
    val stepLimit: Int? = null,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val cachedTokens: Int = 0,
    val origin: String? = null,
) {
    fun with(e: RunEvent): RunSummary = when (e) {
        is RunEvent.TaskStarted -> copy(
            model = e.model,
            startedAtMs = e.atMs,
            origin = e.origin,
            stepLimit = e.stepLimit,
        )
        is RunEvent.Criteria -> copy(criteria = e.criteria)
        is RunEvent.ModelReply -> copy(
            steps = maxOf(steps, e.step),
            inputTokens = inputTokens + (e.inputTokens ?: 0),
            outputTokens = outputTokens + (e.outputTokens ?: 0),
            cachedTokens = cachedTokens + (e.cachedTokens ?: 0),
        )
        is RunEvent.Verifier -> copy(verdict = e.verdict)
        is RunEvent.TaskEnded -> copy(
            endedAtMs = e.atMs,
            outcome = e.outcome,
            answerOrReason = e.answerOrReason,
        )
        is RunEvent.OutcomeJudged -> copy(judged = e.outcome)
        else -> this
    }
}
