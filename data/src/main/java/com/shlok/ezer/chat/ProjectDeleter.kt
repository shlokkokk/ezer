package com.shlok.ezer.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext

/** [keptChildren] did work for a chat of the project, but belong to another project and stay there. */
data class ProjectDeleteImpact(val conversations: Int, val runningTasks: Int, val schedules: Int, val keptChildren: Int = 0)

class ProjectDeleter(
    private val projects: ProjectStore,
    private val conversations: ConversationStore,
    private val active: StateFlow<List<String>>,
    private val cancelTasks: (conversationId: String) -> Unit,
    private val schedulesOf: (conversationId: String) -> List<String>,
    private val deleteProjectWorkspace: suspend (projectId: String) -> Unit,
    private val stopWaitMs: Long = 15_000,
    private val io: CoroutineContext = Dispatchers.IO,
    private val forgetRemoteTasks: (String) -> Unit = {},
    private val onDeleted: suspend (projectId: String, conversationIds: List<String>) -> Unit = { _, _ -> },
    /** Deletes one chat that is in no project, with all that belongs to it. */
    private val deleteChat: suspend (conversationId: String) -> Unit = { withContext(io) { conversations.delete(it) } },
) {
    fun impact(projectId: String): ProjectDeleteImpact {
        val memberIds = memberConversationIds(projectId)
        val (loose, kept) = taskChats(memberIds)
        val going = (memberIds + loose).let { all -> all - runCatching { shared(all) }.getOrDefault(emptyMap()).keys }
        val scheduleCount = going.sumOf { id -> runCatching { schedulesOf(id).size }.getOrDefault(0) }
        return ProjectDeleteImpact(memberIds.count { it in going }, active.value.count { it in going }, scheduleCount, kept.size)
    }

    /** Chats outside the project in which work of its chats was done: those in no project go with it, those of another one stay. */
    private fun taskChats(memberIds: List<String>): Pair<List<String>, List<String>> =
        memberIds.flatMap { id -> runCatching { conversations.deskFamily(id, active.value) }.getOrDefault(emptyList()) }
            .distinct().minus(memberIds.toSet()).partition { conversations.projectId(it) == null }

    /** Tasks of the project that a copy of a chat outside of it still shows. */
    private fun shared(going: List<String>): Map<String, String> =
        conversations.taskHeirs(going.filter { conversations.deskParent(it) != null }, going.toSet())

    suspend fun delete(projectId: String) {
        val memberIds = withContext(io) { memberConversationIds(projectId) }
        withContext(io) {
            val loose = taskChats(memberIds).first
            conversations.handOver(shared(memberIds + loose))
            loose.filter { task -> conversations.deskParent(task)?.let { it in memberIds || it in loose } == true }
        }.forEach { deleteChat(it) }
        val memberSet = memberIds.toSet()
        val activeMembers = active.value.filter { it in memberSet }
        if (activeMembers.isNotEmpty()) {
            activeMembers.forEach(cancelTasks)
            withTimeoutOrNull(stopWaitMs) { active.first { current -> current.none { it in memberSet } } }
        }
        val deletedIds = withContext(io) {
            // Asked again: some have been handed over, and others may have come while the tasks were stopping.
            val allMembers = memberConversationIds(projectId).distinct()
            for (id in allMembers) {
                forgetRemoteTasks(id)
                conversations.delete(id)
            }
            projects.delete(projectId)
            allMembers
        }
        try { deleteProjectWorkspace(projectId) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        try { onDeleted(projectId, deletedIds) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }

    fun memberConversationIds(projectId: String): List<String> =
        conversations.projectConversationIds(projectId, active.value)
}
