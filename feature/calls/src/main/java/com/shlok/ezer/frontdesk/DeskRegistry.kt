package com.shlok.ezer.frontdesk

import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.chat.AndroidBranchWorkspace
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.RetryAttachmentStatus
import com.shlok.ezer.contracts.MiniAppsAccess
import com.shlok.ezer.contracts.TaskMemoryAccess
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.contracts.VoiceDeskAccess
import com.shlok.ezer.contracts.WorkspaceLookup
import com.shlok.ezer.core.engine.frontdesk.DeskBackground
import com.shlok.ezer.core.engine.frontdesk.DeskLedger
import com.shlok.ezer.core.engine.frontdesk.DeskSink
import com.shlok.ezer.core.engine.frontdesk.DeskTaskEntry
import com.shlok.ezer.core.engine.frontdesk.DeskTaskPort
import com.shlok.ezer.core.engine.frontdesk.DeskToolExecutor
import com.shlok.ezer.core.engine.frontdesk.DeskWords
import com.shlok.ezer.core.engine.frontdesk.FrontDesk
import com.shlok.ezer.core.engine.frontdesk.ReportPolicy
import com.shlok.ezer.core.engine.frontdesk.deskBackground
import com.shlok.ezer.contracts.SteerNote
import com.shlok.ezer.contracts.SteerState
import com.shlok.ezer.core.engine.frontdesk.DeskSchedule
import com.shlok.ezer.core.engine.frontdesk.atMoment
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.task.TaskCenterState
import com.shlok.ezer.task.TriggerRuntime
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
import android.content.Context
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.strings.calls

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
    /** Adds what only this moment knows: the time and the schedules that are set. */
    private val moment: (conversationId: String, DeskBackground) -> DeskBackground = { _, background -> background },
    private val clock: () -> Long = System::currentTimeMillis,
    context: CoroutineContext = Dispatchers.Default,
) : VoiceDeskAccess {
    constructor(app: Context) : this(app, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    private constructor(app: Context, scope: CoroutineScope) : this(
        ConversationStore.shared(app),
        AppDeskTaskPort(
            ConversationStore.shared(app),
            TaskCenterState.of(app).runs.map { list -> list.map { TaskRunDesk(app, it) } },
            { TaskCenterState.of(app).runs.value.map { TaskRunDesk(app, it) } },
            { words, child, brief -> TaskService.start(app, words, child, brief = brief) },
            { TaskCenterState.of(app).parallelLimit.value.max },
            scope,
            { S.calls.deskTaskNotStarted },
            { S.taskEngine.interrupted },
            carryFiles = { parent, child -> runBlocking { carryInboxFiles(AndroidBranchWorkspace(app), parent, child) } },
            carryResult = { source, child -> runBlocking { DeskResultFiles.carry(app, ConversationStore.shared(app), source, child) } },
            documentsOf = { id -> DeskResultFiles.documents(app, ConversationStore.shared(app), id) },
            projectOf = WorkspaceLookup.of(app)::projectIdOf,
            closing = TaskCenterState.of(app).closing,
        ),
        DeskNotifier(ConversationStore.shared(app)) { DeskNotifier.post(app, it) },
        AppDeskMemory(
            { TaskMemoryAccess.of(app).store().let { it.reloadIfNeeded(); it.items.value } },
        )::recall,
        miniApps = { said -> withContext(Dispatchers.IO) { MiniAppsAccess.of(app).deskIndex(said) } },
        moment = { conversationId, background ->
            background.atMoment(System::currentTimeMillis, pause = { FeatureFlags.get(app).phonePause() }) {
                withContext(Dispatchers.IO) { TriggerRuntime.list(app) }.map { plan ->
                    DeskSchedule(
                        title = plan.reminderText ?: PageValues.plain(plan.goal), nextAtMs = plan.nextAtMs, on = plan.enabled,
                        repeats = plan.intervalMs != null || plan.calendarTime != null || plan.calendarTimes.isNotEmpty(),
                        here = plan.threadId == conversationId,
                    )
                }
            }
        },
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
        moment(conversationId, deskBackground({ desk(conversationId).active.value }, memory, miniApps))

    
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

private class TaskRunDesk(private val app: Context, private val run: TaskRun) : DeskRun {
    override val conversationId: String get() = run.conversationId
    override val key: String get() = run.key
    override val state: StateFlow<TaskState> get() = run.state
    override val runId: String? get() = run.runId.value
    override fun steer(words: String): Boolean = steerLocally(words, run::steer) { run.steers.value }
    override fun answer(words: String) = TaskService.answer(app, words, run.key)
    override fun cancel() = TaskService.cancel(app, run.key)
}
