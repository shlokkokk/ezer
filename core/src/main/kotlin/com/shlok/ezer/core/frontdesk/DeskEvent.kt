package com.shlok.ezer.core.frontdesk

import com.shlok.ezer.core.agent.TaskState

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

enum class ActionKind { Confirm, Takeover, Prerequisite }

object DeskEvents {
    
    fun classify(taskId: String, previous: TaskState?, next: TaskState): DeskEvent? {
        if (previous == next) return null
        return when (next) {
            TaskState.Idle -> null
            is TaskState.Running -> when {
                previous == null || previous == TaskState.Idle || (previous is TaskState.Held && previous.reason.queued) ->
                    DeskEvent.Started(taskId)
                previous is TaskState.Running -> progressLine(previous.narration, next.narration)?.let { DeskEvent.Progress(taskId, it) }
                else -> null
            }
            is TaskState.WaitingInput -> DeskEvent.NeedsAnswer(taskId, next.prompt, next.options)
            is TaskState.WaitingConfirmation -> DeskEvent.NeedsAction(taskId, ActionKind.Confirm)
            is TaskState.WaitingTakeover -> DeskEvent.NeedsAction(taskId, ActionKind.Takeover)
            is TaskState.Held -> if (next.reason.needsYou) DeskEvent.NeedsAction(taskId, ActionKind.Prerequisite) else null
            is TaskState.Succeeded -> DeskEvent.Succeeded(taskId, next.answer)
            is TaskState.Failed -> DeskEvent.Failed(taskId, next.reason)
            TaskState.Cancelled -> DeskEvent.Cancelled(taskId)
        }
    }

    
    private fun progressLine(before: String?, after: String?): String? {
        val line = deskLine(after) ?: return null
        return line.takeIf { it != deskLine(before) }
    }
}
