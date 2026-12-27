package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.TaskState
import kotlinx.coroutines.flow.StateFlow

data class DeskDocument(
    val name: String,
    val text: String?,
)

sealed interface DispatchOutcome {
    data class Started(val taskId: String) : DispatchOutcome
    data class Queued(val taskId: String, val position: Int) : DispatchOutcome
    data class Failed(val reason: String) : DispatchOutcome
}

interface DeskTaskPort {
    fun dispatch(words: String, title: String, note: String? = null, resultOf: String? = null): DispatchOutcome

    suspend fun dispatchWithFiles(title: String, prepare: suspend (String) -> String): DispatchOutcome =
        DispatchOutcome.Failed("files_unsupported")

    fun named(taskId: String, title: String) {}

    fun documents(taskId: String): List<DeskDocument> = emptyList()

    fun state(taskId: String): StateFlow<TaskState>?

    fun followedTaskOf(taskId: String): String? = null

    fun queuePosition(taskId: String): Int?

    fun steer(taskId: String, words: String): Boolean

    fun answer(taskId: String, words: String): Boolean

    fun cancel(taskId: String): Boolean

    suspend fun closingNote(taskId: String, state: TaskState.Terminal): String? = null
}
