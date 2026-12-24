package com.shlok.ezer.core.agent

import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.verify.AnswerSource

data class GoalChecklist(val items: List<String>, val confirmed: Set<Int>, val stale: Boolean)

sealed interface RunProgress {
    
    data class Replay(val step: Int, val total: Int) : RunProgress
    
    data class Batch(val steps: Int) : RunProgress
    
    data class Task(val name: String, val done: Int?, val total: Int?, val boundary: String?, val goals: GoalChecklist? = null) : RunProgress {
        val display: String get() = listOfNotNull(
            name.ifBlank { null },
            done?.let { d -> total?.let { "$d/$it" } ?: d.toString() },
            boundary?.ifBlank { null },
        ).joinToString(" · ")
    }
    
    data class WaitingForApp(val app: String) : RunProgress
}

/** How many of a known number of things are done. */
data class ProgressCount(val done: Int, val total: Int) {
    val share: Float get() = done.toFloat() / total
}

/** The real count behind a progress. Null when the end is not known: steps without a total say nothing about it. */
val RunProgress.count: ProgressCount?
    get() {
        val (done, total) = when (this) {
            is RunProgress.Replay -> step to total
            is RunProgress.Task -> done to total
            is RunProgress.Batch, is RunProgress.WaitingForApp -> null to null
        }
        if (done == null || total == null || total <= 0) return null
        return ProgressCount(done.coerceIn(0, total), total)
    }

sealed interface TaskState {
    
    sealed interface Terminal : TaskState
    
    data object Idle : TaskState
    
    data class Running(
        val step: Int, val note: String, val tool: String? = null, val progress: RunProgress? = null, val reason: String? = null,
        val narration: String? = null,
        val preview: String? = null,
        val mcpConnector: String? = null,
    ) : TaskState
    
    data class Held(val reason: GateReason) : TaskState
    
    data class WaitingTakeover(
        val reason: String, val message: String,
        val item: String? = null, val amount: String? = null, val address: String? = null,
    ) : TaskState
    data class WaitingInput(val prompt: String, val options: List<String>? = null) : TaskState
    
    /** [copyName] names the app when a work profile or second copy is open. For display only: approvals match on the request. */
    data class WaitingConfirmation(val request: ConfirmationRequest, val taskWide: Boolean = false, val copyName: String? = null) : TaskState
    
    data class Succeeded(
        val answer: String, val verified: Boolean = true, val note: String? = null,
        val sources: List<AnswerSource> = emptyList(), val unconfirmed: List<String> = emptyList(),
        val reviewed: Boolean = true,
    ) : Terminal {
        
        val doubtful: Boolean get() = reviewed && !verified
    }
    
    data class Failed(val reason: String, val kind: FailKind, val code: FailureCode? = null) : Terminal
    data object Cancelled : Terminal
}

data class GateReason(val code: String, val why: String = "", val resumable: Boolean = false, val needsYou: Boolean = false, val ref: String? = null) {
    
    val queued: Boolean get() = code == QUEUED

    
    val waitingSeat: Boolean get() = code == WAITING_SEAT

    companion object {
        const val QUEUED = "queued"
        const val WAITING_SEAT = "waiting_seat"

        
        fun queued(why: String) = GateReason(QUEUED, why)

        
        fun waitingSeat(why: String, ref: String?) = GateReason(WAITING_SEAT, why, ref = ref)
    }
}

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

