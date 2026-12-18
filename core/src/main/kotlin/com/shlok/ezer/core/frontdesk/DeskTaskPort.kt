package com.shlok.ezer.core.frontdesk

import com.shlok.ezer.core.agent.TaskState
import kotlinx.coroutines.flow.StateFlow

interface DeskTaskPort {
    
    fun dispatch(words: String, note: String, parentConversation: String, resultOf: String? = null): DispatchOutcome

    
    suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome =
        DispatchOutcome.Failed("files_unsupported")

    
    fun named(taskId: String, title: String) {}

    
    fun documents(taskId: String): List<DeskDocument> = emptyList()

    
    fun state(taskId: String): StateFlow<TaskState>?

    
    fun followedTaskOf(runKey: String): String? = null

    
    fun queuePosition(taskId: String): Int?

    
    fun steer(taskId: String, words: String): Boolean

    
    fun answer(taskId: String, words: String): Boolean

    
    fun cancel(taskId: String): Boolean

    
    suspend fun closingNote(taskId: String, end: TaskState.Terminal): String? = null
}

data class DeskDocument(val name: String, val text: String?)

sealed interface DispatchOutcome {
    data class Started(val taskId: String) : DispatchOutcome
    data class Queued(val taskId: String, val position: Int) : DispatchOutcome
    data class Failed(val reason: String) : DispatchOutcome
}
