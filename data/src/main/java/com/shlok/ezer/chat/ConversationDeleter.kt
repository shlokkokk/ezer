package com.shlok.ezer.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext

data class DeleteImpact(val runningTask: Boolean, val schedules: Int, val keptChildren: Int = 0)

data class DeleteBatch(val total: Int, val done: Int, val failed: Int) {
    
    val finished: Boolean get() = done >= total
}

class ConversationDeleter(
    private val store: ConversationStore,
    
    private val active: StateFlow<List<String>>,
    
    private val cancelTasks: (conversationId: String) -> Unit,
    
    private val schedulesOf: (conversationId: String) -> List<String>,
    
    private val deleteWorkspace: suspend (conversationId: String) -> Unit,
    
    private val stopWaitMs: Long = 15_000,
    
    private val io: CoroutineContext = Dispatchers.IO,
    private val forgetRemoteTasks: (String) -> Unit = {},
    private val isSharedWorkspace: (String) -> Boolean = { store.projectId(it) != null },
    private val deleteRuns: suspend (Set<String>) -> Unit = {},
    private val onDeleted: suspend (String) -> Unit = {},
) {
    fun impact(conversationId: String): DeleteImpact =
        DeleteImpact(conversationId in active.value, runCatching { schedulesOf(conversationId).size }.getOrDefault(0),
            runCatching { store.deskChildren(conversationId).size }.getOrDefault(0))

    suspend fun delete(conversationId: String) {
        if (conversationId in active.value) {
            cancelTasks(conversationId)
            withTimeoutOrNull(stopWaitMs) { active.first { conversationId !in it } }
        }
        // Read before the chat goes: afterwards nobody knows which records were its own.
        val runs = try { withContext(io) { store.runsOnlyIn(conversationId) } } catch (e: CancellationException) { throw e } catch (e: Exception) { emptySet() }
        val sharedWorkspace = withContext(io) {
            val shared = isSharedWorkspace(conversationId)
            forgetRemoteTasks(conversationId)
            store.delete(conversationId)
            shared
        }
        // Only clean up standalone attachments after history is removed; shared project workspaces stay intact.
        if (!sharedWorkspace) {
            try { deleteWorkspace(conversationId) } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        }
        try { withContext(io) { deleteRuns(runs) } } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        try { onDeleted(conversationId) } catch (e: CancellationException) { throw e } catch (e: Exception) { }
    }
}
