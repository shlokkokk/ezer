package com.shlok.ezer.frontdesk

import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.context.Conversation
import com.shlok.ezer.core.engine.agent.talk.AttachmentLines
import com.shlok.ezer.core.engine.frontdesk.DeskTaskPort
import com.shlok.ezer.core.engine.frontdesk.DispatchOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val CARRIED_FILES = "Files the user sent earlier in this conversation, now in the workspace:"

internal const val CARRIED_RESULT_FILES = "Files the previous task handed to the user, now in the workspace:"

const val DESK_START_TIMEOUT_MS = 60_000L

const val DESK_CLOSING_TIMEOUT_MS = 120_000L

interface DeskRun {
    val conversationId: String
    
    val key: String
    val state: StateFlow<TaskState>
    
    val runId: String? get() = null

    
    fun steer(words: String): Boolean
    fun answer(words: String)
    fun cancel()
}

class AppDeskTaskPort(
    private val conversations: ConversationStore,
    private val runs: Flow<List<DeskRun>>,
    private val current: () -> List<DeskRun>,
    private val start: (words: String, conversationId: String, brief: String?) -> Unit,
    private val parallelLimit: () -> Int,
    private val scope: CoroutineScope,
    private val notStarted: () -> String,
    private val interrupted: () -> String,
    private val startTimeoutMs: Long = DESK_START_TIMEOUT_MS,
    
    private val carryFiles: (parent: String, child: String) -> List<Pair<String, Long>> = { _, _ -> emptyList() },
    
    private val carryResult: (resultOf: String, child: String) -> List<Pair<String, Long>> = { _, _ -> emptyList() },
    
    private val documentsOf: (taskId: String) -> List<com.shlok.ezer.core.engine.frontdesk.DeskDocument> = { emptyList() },
    
    private val projectOf: (conversation: String) -> String? = conversations::projectId,
    
    private val closing: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    private val closingTimeoutMs: Long = DESK_CLOSING_TIMEOUT_MS,
) : DeskTaskPort {
    
    private class Followed(val state: MutableStateFlow<TaskState>, val queuedAt: Int?, val adopted: Boolean = false) {
        
        @Volatile var seen = false
        
        @Volatile var runKey: String? = null
        
        @Volatile var runId: String? = null
    }

    private val followed = HashMap<String, Followed>()

    
    override fun named(taskId: String, title: String) {
        conversations.setTitle(taskId, title)
    }

    
    override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome {
        val child = openChild(parentConversation)
        val files = runCatching { carryFiles(parentConversation, child) }.getOrDefault(emptyList())
        val results = resultOf?.let { runCatching { carryResult(it, child) }.getOrDefault(emptyList()) }.orEmpty()
        return startIn(child, words, note, files, results)
    }

    override fun documents(taskId: String) = runCatching { documentsOf(taskId) }.getOrDefault(emptyList())

    
    override suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome {
        val child = openChild(parentConversation)
        val words = try {
            prepare(child)
        } catch (e: CancellationException) {
            runCatching { conversations.delete(child) }
            throw e
        } catch (e: Exception) {
            runCatching { conversations.delete(child) }
            return DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "prepare_failed")
        }
        if (words.isNullOrBlank()) {
            runCatching { conversations.delete(child) }
            return DispatchOutcome.Failed("files_not_ready")
        }
        return startIn(child, words, "")
    }

    
    private fun openChild(parentConversation: String): String =
        conversations.newConversation().also { child ->
            conversations.setDeskParent(child, parentConversation)
            runCatching { projectOf(parentConversation) }.getOrNull()?.let { conversations.setProject(child, it) }
        }

    
    @Synchronized
    private fun startIn(
        child: String, words: String, note: String,
        files: List<Pair<String, Long>> = emptyList(), results: List<Pair<String, Long>> = emptyList(),
    ): DispatchOutcome {
        val outcome = predict(child)
        val entry = Followed(MutableStateFlow(TaskState.Idle), (outcome as? DispatchOutcome.Queued)?.position)
        followed[child] = entry
        try {
            val carried = if (files.isEmpty()) "" else AttachmentLines.composeBytes(CARRIED_FILES, files)
            val fromResult = if (results.isEmpty()) "" else AttachmentLines.composeBytes(CARRIED_RESULT_FILES, results)
            start(words, child, listOf(note.trim(), carried, fromResult).filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { null })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            followed.remove(child)
            runCatching { conversations.delete(child) }
            return DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "start_failed")
        }
        mirror(child, entry)
        return outcome
    }

    
    private fun predict(child: String): DispatchOutcome {
        val live = current()
        val unseen = followed.values.filter { !it.adopted && !it.seen && it.state.value !is TaskState.Terminal }
        val running = live.count { !it.queued() && it.state.value !is TaskState.Terminal } + unseen.count { it.queuedAt == null }
        val queued = live.count { it.queued() } + unseen.count { it.queuedAt != null }
        return if (running < parallelLimit().coerceAtLeast(1)) DispatchOutcome.Started(child)
        else DispatchOutcome.Queued(child, queued + 1)
    }

    @Synchronized
    override fun state(taskId: String): StateFlow<TaskState>? {
        followed[taskId]?.let { return it.state.asStateFlow() }
        if (conversations.deskParent(taskId) == null) return null
        val live = current().firstOrNull { it.conversationId == taskId }
        val initial = live?.state?.value ?: ended(taskId) ?: TaskState.Failed(interrupted(), FailKind.Interrupted)
        val entry = Followed(MutableStateFlow(initial), null, adopted = true)
        entry.runKey = live?.key
        followed[taskId] = entry
        if (initial !is TaskState.Terminal) mirror(taskId, entry, live)
        return entry.state.asStateFlow()
    }

    @Synchronized
    override fun followedTaskOf(runKey: String): String? = followed.entries.firstOrNull { it.value.runKey == runKey }?.key

    override fun queuePosition(taskId: String): Int? {
        val live = current()
        val run = live.firstOrNull { it.conversationId == taskId }
        if (run != null) {
            if (!run.queued()) return null
            return live.filter { it.queued() }.indexOfFirst { it.conversationId == taskId } + 1
        }
        val entry = synchronized(this) { followed[taskId] } ?: return null
        return entry.queuedAt?.takeIf { !entry.seen && entry.state.value !is TaskState.Terminal }
    }

    override fun steer(taskId: String, words: String): Boolean {
        val run = live(taskId) ?: return false
        if (run.state.value !is TaskState.Running) return false
        return run.steer(words)
    }

    override fun answer(taskId: String, words: String): Boolean {
        val run = live(taskId) ?: return false
        if (run.state.value !is TaskState.WaitingInput) return false
        run.answer(words)
        return true
    }

    override fun cancel(taskId: String): Boolean {
        val run = live(taskId) ?: return false
        if (run.state.value is TaskState.Terminal) return false
        run.cancel()
        return true
    }

    @Synchronized
    private fun live(taskId: String): DeskRun? {
        val entry = followed[taskId] ?: return null
        if (entry.state.value is TaskState.Terminal) return null
        val runKey = entry.runKey ?: return null
        return current().firstOrNull { it.conversationId == taskId && it.key == runKey }
    }

    
    private fun mirror(child: String, entry: Followed, adoptedRun: DeskRun? = null) {
        scope.launch {
            val run = adoptedRun ?: withTimeoutOrNull(startTimeoutMs) {
                runs.mapNotNull { list -> list.firstOrNull { it.conversationId == child } }.first()
            }
            if (run == null) {
                entry.state.value = ended(child) ?: TaskState.Failed(notStarted(), FailKind.Environment)
                return@launch
            }
            entry.runKey = run.key
            entry.seen = true
            run.state.transformWhile { emit(it); it !is TaskState.Terminal }.collect {
                if (it is TaskState.Terminal) entry.runId = run.runId
                entry.state.value = it
            }
        }
    }

    
    override suspend fun closingNote(taskId: String, end: TaskState.Terminal): String? {
        if (end !is TaskState.Cancelled && end !is TaskState.Failed) return null
        val runId = synchronized(this) { followed[taskId]?.runId } ?: return null
        withTimeoutOrNull(closingTimeoutMs) { closing.first { taskId !in it } }
        val turn = withContext(Dispatchers.IO) { conversations.turns(taskId).lastOrNull { it.runId == runId } } ?: return null
        return when (end) {
            TaskState.Cancelled -> Conversation.stopSummary(turn)
            is TaskState.Failed -> turn.outcome.trim().removePrefix(end.reason.trim()).trim().takeIf { it.isNotEmpty() && it != turn.outcome.trim() }
            else -> null
        }
    }

    
    private fun ended(child: String): TaskState.Terminal? {
        val last: Turn = conversations.turns(child).lastOrNull { it.userText.isNotBlank() } ?: return null
        return when (last.status) {
            "succeeded" -> TaskState.Succeeded(last.outcome)
            "unverified" -> TaskState.Succeeded(last.outcome, verified = false, note = last.note)
            "cancelled" -> TaskState.Cancelled
            else -> TaskState.Failed(last.outcome, FailKind.Environment)
        }
    }

    private fun DeskRun.queued(): Boolean = (state.value as? TaskState.Held)?.reason?.queued == true
}
