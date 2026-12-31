package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.TaskState

/** What the user has to do for a task: allow a step, take over the phone, or put something right first. */
enum class ActionKind { Confirm, Takeover, Prerequisite }

/** Something that happened to a task. */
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
    /** What the step from one state to the next means for the user. Null when it means nothing. */
    fun classify(taskId: String, previous: TaskState?, next: TaskState): DeskEvent? = if (previous == next) null else when (next) {
        TaskState.Idle -> null
        is TaskState.Running -> running(taskId, previous, next)
        is TaskState.Held -> DeskEvent.NeedsAction(taskId, ActionKind.Prerequisite).takeIf { next.reason.needsYou }
        is TaskState.WaitingInput -> DeskEvent.NeedsAnswer(taskId, next.prompt, next.options)
        is TaskState.WaitingConfirmation -> DeskEvent.NeedsAction(taskId, ActionKind.Confirm)
        is TaskState.WaitingTakeover -> DeskEvent.NeedsAction(taskId, ActionKind.Takeover)
        is TaskState.Succeeded -> DeskEvent.Succeeded(taskId, next.answer)
        is TaskState.Failed -> DeskEvent.Failed(taskId, next.reason)
        TaskState.Cancelled -> DeskEvent.Cancelled(taskId)
    }

    /** Going on after a question or a wait for the user is no news. */
    private fun running(taskId: String, previous: TaskState?, next: TaskState.Running): DeskEvent? = when (previous) {
        null, TaskState.Idle -> DeskEvent.Started(taskId)
        is TaskState.Held -> DeskEvent.Started(taskId).takeIf { previous.reason.queued }
        is TaskState.Running -> deskLine(next.narration)?.takeIf { it != deskLine(previous.narration) }?.let { DeskEvent.Progress(taskId, it) }
        else -> null
    }
}
