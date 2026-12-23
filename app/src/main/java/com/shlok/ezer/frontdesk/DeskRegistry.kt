package com.shlok.ezer.frontdesk

import com.shlok.ezer.EzerApp
import com.shlok.ezer.R
import com.shlok.ezer.chat.AndroidBranchWorkspace
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.RetryAttachmentStatus
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.contracts.VoiceDeskAccess
import com.shlok.ezer.core.frontdesk.DeskBackground
import com.shlok.ezer.core.frontdesk.DeskLedger
import com.shlok.ezer.core.frontdesk.DeskSink
import com.shlok.ezer.core.frontdesk.DeskTaskEntry
import com.shlok.ezer.core.frontdesk.DeskTaskPort
import com.shlok.ezer.core.frontdesk.DeskToolExecutor
import com.shlok.ezer.core.frontdesk.DeskWords
import com.shlok.ezer.core.frontdesk.FrontDesk
import com.shlok.ezer.core.frontdesk.ReportPolicy
import com.shlok.ezer.core.frontdesk.deskBackground
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.miniapp.MiniApps
import com.shlok.ezer.task.SteerNote
import com.shlok.ezer.task.SteerState
import com.shlok.ezer.task.TaskRun
import com.shlok.ezer.task.TaskService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.CoroutineContext

internal suspend fun carryInboxFiles(workspace: AndroidBranchWorkspace, parent: String, child: String): List<Pair<String, Long>> =
    workspace.copyWholeInbox(parent, child)
        .filter { it.status == RetryAttachmentStatus.COPIED && it.sizeBytes != null }
        .map { it.path to it.sizeBytes!! }

class DeskRegistry(
    private val conversations: ConversationStore,
    private val tasks: DeskTaskPort,
    private val sink: DeskSink,
    private val memory: suspend (String) -> String?,
    
    private val miniApps: suspend (String) -> String? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
    context: CoroutineContext = Dispatchers.Default,
) : VoiceDeskAccess {
    constructor(app: EzerApp) : this(app, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    private constructor(app: EzerApp, scope: CoroutineScope) : this(
        app.conversations,
        AppDeskTaskPort(
            app.conversations,
            app.taskState.runs.map { list -> list.map { TaskRunDesk(app, it) } },
            { app.taskState.runs.value.map { TaskRunDesk(app, it) } },
            { words, child, brief -> TaskService.start(app, words, child, brief = brief) },
            { app.taskState.parallelLimit.value.max },
            scope,
            { tr(R.string.desk_task_not_started) },
            { tr(R.string.task_interrupted) },
            carryFiles = { parent, child -> runBlocking { carryInboxFiles(AndroidBranchWorkspace(app), parent, child) } },
            carryResult = { source, child -> runBlocking { DeskResultFiles.carry(app, app.conversations, source, child) } },
            documentsOf = { id -> DeskResultFiles.documents(app, app.conversations, id) },
            projectOf = app.workspaceResolver::projectIdOf,
            closing = app.taskState.closing,
        ),
        DeskNotifier(app.conversations) { DeskNotifier.post(app, it) },
        AppDeskMemory(
            { app.memory.store().let { it.reloadIfNeeded(); it.items.value } },
        )::recall,
        miniApps = { said -> withContext(Dispatchers.IO) { MiniApps.get(app).deskIndex(said) } },
    )

    private val root = SupervisorJob()
    private val scope = CoroutineScope(root + context)

    private class Desk(val desk: FrontDesk, val ledger: DeskLedger, val scope: CoroutineScope)

    private val desks = HashMap<String, Desk>()

    init {
        scope.launch { conversations.deletions.collect(::forget) }
    }

    
    override fun desk(conversationId: String): FrontDesk = entry(conversationId).desk

    
    fun existing(conversationId: String): FrontDesk? = synchronized(desks) { desks[conversationId]?.desk }

    
    override fun executor(conversationId: String, words: DeskWords): DeskToolExecutor {
        val entry = entry(conversationId)
        return DeskToolExecutor(tasks, entry.ledger, words, clock, conversationId) { entry.desk.track(it.taskId, it.title) }
    }

    
    override fun background(conversationId: String): DeskBackground =
        deskBackground({ desk(conversationId).active.value }, memory, miniApps)

    
    fun reportsEnding(runKey: String, end: TaskState): Boolean {
        if (end !is TaskState.Terminal || !ReportPolicy.saysEnding(end)) return false
        val taskId = tasks.followedTaskOf(runKey) ?: return false
        return synchronized(desks) { desks.values.any { it.desk.tracks(taskId) } }
    }

    
    fun forget(conversationId: String) {
        val removed = synchronized(desks) { desks.remove(conversationId) } ?: return
        removed.scope.cancel()
    }

    private fun entry(conversationId: String): Desk {
        synchronized(desks) { desks[conversationId]?.let { return it } }
        val restored = restoredEntries(conversationId)
        val entry = synchronized(desks) {
            desks[conversationId]?.let { return it }
            val deskScope = CoroutineScope(scope.coroutineContext + SupervisorJob(root))
            val ledger = DeskLedger()
            Desk(FrontDesk(conversationId, deskScope, tasks, ledger, ReportPolicy(clock), sink, clock), ledger, deskScope)
                .also { desks[conversationId] = it }
        }
        entry.desk.restore(restored)
        return entry
    }

    
    private fun restoredEntries(conversationId: String): List<DeskTaskEntry> {
        val firstSeen = LinkedHashMap<String, com.shlok.ezer.core.agent.Turn>()
        for (turn in conversations.turns(conversationId)) for (id in turn.deskTasks) firstSeen.putIfAbsent(id, turn)
        return firstSeen.map { (child, parentTurn) ->
            val first = conversations.turns(child).firstOrNull()
            val words = first?.userText.orEmpty()
            val title = conversations.title(child) ?: words.ifBlank { parentTurn.userText }
            DeskTaskEntry(child, title, words, first?.atMs ?: parentTurn.atMs ?: 0L)
        }
    }

}

internal fun steerLocally(words: String, steer: (text: String, messageId: String) -> Unit, notes: () -> List<SteerNote>): Boolean {
    val id = UUID.randomUUID().toString()
    steer(words, id)
    return when (notes().firstOrNull { it.id == id }?.state) {
        null, SteerState.Cancelled, SteerState.Withdrawn -> false
        else -> true
    }
}

private class TaskRunDesk(private val app: EzerApp, private val run: TaskRun) : DeskRun {
    override val conversationId: String get() = run.conversationId
    override val key: String get() = run.key
    override val state: StateFlow<TaskState> get() = run.state
    override val runId: String? get() = run.runId.value
    override fun steer(words: String): Boolean = steerLocally(words, run::steer) { run.steers.value }
    override fun answer(words: String) = TaskService.answer(app, words, run.key)
    override fun cancel() = TaskService.cancel(app, run.key)
}
