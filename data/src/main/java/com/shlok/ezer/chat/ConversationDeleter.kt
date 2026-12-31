package com.shlok.ezer.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext

/** What goes with a chat: [taskChats] are the separate chats in which its work was done. Schedules stay. */
data class DeleteImpact(val runningTask: Boolean, val schedules: Int, val taskChats: Int = 0)

data class DeleteBatch(val total: Int, val done: Int, val failed: Int) {
    
    val finished: Boolean get() = done >= total
}

/** The chats in which the work of [parent] was done or is being done, and theirs. One that has just started is only in [active]. */
internal fun ConversationStore.deskFamily(parent: String, active: List<String>): List<String> {
    val found = LinkedHashSet<String>()
    val open = ArrayDeque(listOf(parent))
    while (open.isNotEmpty()) {
        val next = open.removeFirst()
        (deskChildren(next) + active.filter { deskParent(it) == next }).forEach { if (it != parent && found.add(it)) open += it }
    }
    return found.toList()
}

/**
 * Which of [tasks] are also shown by a copy of the chat that stays when [going] are deleted, and by which one. A copy shows the
 * same task cards, so what is behind them moves to it instead of being deleted.
 */
internal fun ConversationStore.taskHeirs(tasks: List<String>, going: Set<String>): Map<String, String> {
    if (tasks.isEmpty()) return emptyMap()
    val heirs = LinkedHashMap<String, String>()
    val copies = dir.listFiles { f -> f.name.endsWith(".branch") }.orEmpty().map { it.name.removeSuffix(".branch") }.sorted()
    for (copy in copies) {
        if (copy in going || copy in tasks || !file(copy).isFile) continue
        val text = runCatching { file(copy).readText() }.getOrNull() ?: continue
        tasks.forEach { if (it in text) heirs.putIfAbsent(it, copy) }
    }
    return heirs
}

internal fun ConversationStore.handOver(heirs: Map<String, String>) = heirs.forEach { (task, copy) ->
    setDeskParent(task, copy)
    setProject(task, projectId(copy))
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
    fun impact(conversationId: String): DeleteImpact {
        val tasks = runCatching {
            val family = store.deskFamily(conversationId, active.value)
            family - store.taskHeirs(family, setOf(conversationId)).keys
        }.getOrDefault(emptyList())
        val all = tasks + conversationId
        return DeleteImpact(all.any { it in active.value }, all.sumOf { id -> runCatching { schedulesOf(id).size }.getOrDefault(0) }, tasks.size)
    }

    /**
     * Deletes the chat and the chats in which its work was done. Those go first: when one of them cannot be deleted the chat
     * is still there, and nothing is left without an owner.
     */
    suspend fun delete(conversationId: String) {
        val known = withContext(io) { store.deskFamily(conversationId, active.value) }
        stop(known + conversationId)
        // Asked again: a task may have been started while the others were stopping. One that had saved nothing is only in the first list.
        val tasks = (known + withContext(io) { store.deskFamily(conversationId, active.value) }).distinct()
        stop(tasks)
        val kept = withContext(io) { store.taskHeirs(tasks, setOf(conversationId)).also(store::handOver) }
        ((tasks - kept.keys).asReversed() + conversationId).forEach { deleteOne(it) }
    }

    private suspend fun stop(ids: List<String>) {
        val running = ids.filter { it in active.value }
        if (running.isEmpty()) return
        running.forEach(cancelTasks)
        withTimeoutOrNull(stopWaitMs) { active.first { now -> running.none { it in now } } }
    }

    private suspend fun deleteOne(conversationId: String) {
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
