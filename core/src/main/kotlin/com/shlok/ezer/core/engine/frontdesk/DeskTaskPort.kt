package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.TaskState
import kotlinx.coroutines.flow.StateFlow

/** A file a task handed to the user. [text] is null when it is not a text. */
data class DeskDocument(val name: String, val text: String?)

sealed interface DispatchOutcome {
    data class Started(val taskId: String) : DispatchOutcome
    data class Queued(val taskId: String, val position: Int) : DispatchOutcome
    data class Failed(val reason: String) : DispatchOutcome
}

/** What the front desk needs from the part that runs the tasks. */
interface DeskTaskPort {
    /** [note]: what the assistant adds of its own. [resultOf]: a finished task whose files go along. */
    fun dispatch(words: String, note: String, parentConversation: String, resultOf: String? = null): DispatchOutcome

    /** [prepare] puts the files into the new conversation and returns the text to start with, or null when that failed. */
    suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome =
        DispatchOutcome.Failed("files_unsupported")

    fun named(taskId: String, title: String) {}
    fun documents(taskId: String): List<DeskDocument> = emptyList()

    /** Null for a task that is not known any more. */
    fun state(taskId: String): StateFlow<TaskState>?
    fun followedTaskOf(runKey: String): String? = null
    fun queuePosition(taskId: String): Int?

    // Each returns whether the task took it.
    fun steer(taskId: String, words: String): Boolean
    fun answer(taskId: String, words: String): Boolean
    fun cancel(taskId: String): Boolean

    /** What to add when telling that a task ended early: how far it came. */
    suspend fun closingNote(taskId: String, end: TaskState.Terminal): String? = null
}
