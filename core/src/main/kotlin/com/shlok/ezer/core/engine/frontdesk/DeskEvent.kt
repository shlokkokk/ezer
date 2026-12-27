package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.TaskState

enum class ActionKind {
    Confirm,
    Takeover,
    Prerequisite,
}

sealed interface DeskEvent {
    val taskId: String

    data class Started(override val taskId: String) : DeskEvent
    data class Queued(override val taskId: String, val position: Int) : DeskEvent
    data class Progress(override val taskId: String, val line: String) : DeskEvent
    data class NeedsAnswer(override val taskId: String, val prompt: String, val options: List<String>?) : DeskEvent
    data class NeedsAction(override val taskId: String, val kind: ActionKind) : DeskEvent
    data class Succeeded(override val taskId: String, val answer: String) : DeskEvent
    data class Failed(override val taskId: String, val reason: String, val progress: String? = null) : DeskEvent
    data class Cancelled(override val taskId: String, val note: String? = null) : DeskEvent
}

object DeskEvents {
    fun classify(taskId: String, previous: TaskState?, next: TaskState): DeskEvent? = when (next) {
        is TaskState.Idle -> null
        is TaskState.Running -> when {
            previous == null || previous is TaskState.Idle || (previous is TaskState.Held && previous.reason.queued) -> DeskEvent.Started(taskId)
            previous is TaskState.Running -> {
                val line = deskLine(next.narration)
                val prevLine = deskLine(previous.narration)
                if (line != null && line != prevLine) DeskEvent.Progress(taskId, line) else null
            }
            else -> null
        }
        is TaskState.Held -> {
            if (previous == next || next.reason.queued || next.reason.waitingSeat) null
            else if (next.reason.needsYou) DeskEvent.NeedsAction(taskId, ActionKind.Prerequisite)
            else null
        }
        is TaskState.WaitingInput -> {
            if (previous == next) null
            else DeskEvent.NeedsAnswer(taskId, next.prompt, next.options)
        }
        is TaskState.WaitingConfirmation -> {
            if (previous is TaskState.WaitingConfirmation && previous.request == next.request) null
            else DeskEvent.NeedsAction(taskId, ActionKind.Confirm)
        }
        is TaskState.WaitingTakeover -> {
            if (previous is TaskState.WaitingTakeover && previous.reason == next.reason && previous.message == next.message) null
            else DeskEvent.NeedsAction(taskId, ActionKind.Takeover)
        }
        is TaskState.Succeeded -> if (previous is TaskState.Terminal) null else DeskEvent.Succeeded(taskId, next.answer)
        is TaskState.Failed -> if (previous is TaskState.Terminal) null else DeskEvent.Failed(taskId, next.reason)
        is TaskState.Cancelled -> if (previous is TaskState.Terminal) null else DeskEvent.Cancelled(taskId)
    }
}
