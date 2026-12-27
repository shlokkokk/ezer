package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.engine.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.verify.AnswerSource

enum class FailKind {
    GaveUp,
    Model,
    Guard,
    StepLimit,
    TokenLimit,
    TimeLimit,
    Environment,
    Interrupted,
}

data class GateReason(
    val code: String,
    val why: String = "",
    val resumable: Boolean = false,
    val needsYou: Boolean = false,
    val ref: String? = null,
) {
    val queued: Boolean get() = code == QUEUED
    val waitingSeat: Boolean get() = code == WAITING_SEAT

    companion object {
        const val QUEUED = "queued"
        const val WAITING_SEAT = "waiting_seat"

        fun queued(why: String): GateReason = GateReason(code = QUEUED, why = why, resumable = true)
        fun waitingSeat(why: String, ref: String? = null): GateReason =
            GateReason(code = WAITING_SEAT, why = why, resumable = true, needsYou = true, ref = ref)
    }
}

data class GoalChecklist(
    val items: List<String>,
    val confirmed: Set<Int> = emptySet(),
    val stale: Boolean = false,
)

data class ProgressCount(val done: Int, val total: Int)

sealed interface RunProgress {
    data class Replay(val step: Int, val total: Int) : RunProgress
    data class Batch(val steps: Int) : RunProgress
    data class Task(
        val name: String,
        val done: Int? = null,
        val total: Int? = null,
        val boundary: String? = null,
        val goals: GoalChecklist? = null,
    ) : RunProgress {
        val display: String
            get() {
                val countPart = when {
                    done != null && total != null -> "$done/$total"
                    done != null -> "$done"
                    else -> ""
                }
                return listOfNotNull(
                    name.takeIf { it.isNotBlank() },
                    countPart.takeIf { it.isNotBlank() },
                    boundary?.takeIf { it.isNotBlank() },
                ).joinToString(" | ")
            }
    }
    data class WaitingForApp(val app: String) : RunProgress
}

val RunProgress.count: ProgressCount?
    get() = when (this) {
        is RunProgress.Replay -> if (total > 0) ProgressCount(done = step.coerceIn(0, total), total = total) else null
        is RunProgress.Task -> if (done != null && total != null && total > 0) {
            ProgressCount(done = done.coerceIn(0, total), total = total)
        } else {
            null
        }
        is RunProgress.Batch, is RunProgress.WaitingForApp -> null
    }

sealed interface TaskState {
    sealed interface Terminal : TaskState

    data object Idle : TaskState

    data class Running(
        val step: Int,
        val note: String = "",
        val tool: String? = null,
        val progress: RunProgress? = null,
        val reason: String? = null,
        val narration: String? = null,
        val preview: String? = null,
    ) : TaskState

    data class Held(val reason: GateReason) : TaskState

    data class WaitingTakeover(
        val reason: String,
        val message: String,
        val item: String? = null,
        val amount: String? = null,
        val address: String? = null,
    ) : TaskState

    data class WaitingInput(
        val prompt: String,
        val options: List<String>? = null,
    ) : TaskState

    data class WaitingConfirmation(
        val request: ConfirmationRequest,
        val allowTask: Boolean = false,
        val choices: List<ConfirmChoice> = listOf(ConfirmChoice.Once, ConfirmChoice.Deny),
    ) : TaskState

    data class Succeeded(
        val answer: String,
        val verified: Boolean = true,
        val note: String? = null,
        val sources: List<AnswerSource> = emptyList(),
        val unconfirmed: List<String> = emptyList(),
        val reviewed: Boolean = true,
    ) : Terminal {
        val doubtful: Boolean get() = reviewed && !verified
        val wireOutcome: String get() = if (doubtful) "unverified" else "succeeded"
    }

    data class Failed(
        val reason: String,
        val kind: FailKind = FailKind.Model,
        val code: FailureCode? = null,
    ) : Terminal

    data object Cancelled : Terminal
}
