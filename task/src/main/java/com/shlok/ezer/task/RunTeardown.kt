package com.shlok.ezer.task

import android.util.Log
import com.shlok.ezer.contracts.ConversationAccess
import com.shlok.ezer.contracts.TaskMemoryAccess
import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.end.JudgedOutcome
import com.shlok.ezer.core.engine.agent.end.OutcomeJudge
import com.shlok.ezer.core.engine.agent.end.StopSummary
import com.shlok.ezer.core.engine.agent.previewOnly
import com.shlok.ezer.core.engine.agent.progress.LearnGate
import com.shlok.ezer.core.engine.knowledge.AppKnowledgeDrafter
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.engine.memory.MemoryExtractor
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.engine.memory.TaskMemoryRecorder
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.proactive.NoticeRuns
import com.shlok.ezer.core.engine.skills.SkillDrafter
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.engine.replay.RouteRecorder
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.i18n.ToolLabels
import com.shlok.ezer.knowledge.FileRouteStore
import com.shlok.ezer.platform.AppLabels
import com.shlok.ezer.record.RunRecordStore
import com.shlok.ezer.settings.MemorySwitches
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal class LearnKit(
    val switches: MemorySwitches, val memory: MemoryStore?, val utterances: UserUtterances?, val dispatcher: ToolDispatcher,
    val agent: AgentLoop, val catalog: GuideCatalog, val knowledge: KnowledgeStore,
    val model: ChatModel, val light: ChatModel?, val runRecords: RunRecordStore?,
    val routesOn: Boolean, val priorTurns: List<Turn>,
)

internal class RunTeardown(
    private val service: TaskService,
    private val conversationId: String,
    private val goal: String,
    private val state: TaskRunState,
    private val kit: () -> LearnKit?,
    private val env: TaskEnvironment,
    private val memoryRuntime: TaskMemoryAccess,
    private val snapshot: () -> TaskModelSnapshot?,
    private val routeStore: FileRouteStore,
    private val noticeTainted: () -> Boolean,
    private val provenance: () -> RunProvenance,
) {
    
    suspend fun checkpointSummary(): String? {
        val k = kit()
        val runId = state._runId.value
        val recorded = withContext(Dispatchers.IO) {
            try {
                runId?.let { id -> k?.runRecords?.events(id) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        val events = recorded?.takeIf { StopSummary.worthSaying(it, null) } ?: synchronized(state.activityLog) { state.activityLog.toList() }
        if (!StopSummary.worthSaying(events, null)) return null
        val lang = com.shlok.ezer.i18n.AppLanguage.resolvedTag(service)
        val labels = ToolLabels()
        return StopSummary.plain(k?.agent?.taskText ?: goal, events, null, labels::label, {
            AppLabels.label(service, it)
        }, language = lang)
    }

    
    suspend fun stopSummary(draft: String?): String? {
        val k = kit()
        val runId = state._runId.value
        val recorded = withContext(Dispatchers.IO) { runId?.let { id -> runCatching { k?.runRecords?.events(id) }.getOrNull() } }
        val events = recorded?.takeIf { e -> e.any { it is RunEvent.Activity } } ?: synchronized(state.activityLog) { state.activityLog.toList() }
        if (!StopSummary.worthSaying(events, draft)) return null
        val (main, light) = if (k != null) k.model to k.light else snapshot()?.let { it.oneShotMain to it.oneShotLight } ?: (null to null)
        val lang = com.shlok.ezer.i18n.AppLanguage.resolvedTag(service)
        val labels = ToolLabels()
        return StopSummary(light ?: main, main, language = lang).summarize(k?.agent?.taskText ?: goal, events, draft, labels::label) {
            AppLabels.label(service, it)
        }
    }

    
    suspend fun settleOutcome(end: TaskState, conversations: ConversationAccess): JudgedOutcome? {
        val k = kit() ?: return null
        if (end !is TaskState.Succeeded || !k.agent.handsOn) return null
        val judged = if (k.agent.previewOnly) JudgedOutcome(RunOutcome.Preview) else OutcomeJudge(k.light ?: k.model, k.model).judge(k.agent.taskText ?: goal, end.answer, k.priorTurns)
        val runId = state._runId.value
        if (runId != null) withContext(Dispatchers.IO) {
            k.runRecords?.append(runId, judged.event(System.currentTimeMillis()))
            if (com.shlok.ezer.platform.AppInfo.of(service).debug) k.runRecords?.mirrorToExternal(runId)
            runCatching { conversations.updateTurn(conversationId, runId) { it.copy(result = judged.outcome.wire) } }
                .onFailure { EzerLog.w(TAG, "could not save run outcome", it) }
        }
        k.agent.noteOutcome(judged.outcome)
        if (runId != null && LearnGate.shouldSaveRoute(k.routesOn, end, judged.outcome, runId, goal)) k.runRecords?.let { s ->
            saveRoute(goal, withContext(Dispatchers.IO) { s.events(runId) }, k.dispatcher.index)
        }
        return judged
    }

    
    suspend fun learnAfter(end: TaskState, outcome: RunOutcome?, conversations: ConversationAccess) {
        rememberTask()
        val k = kit() ?: return
        if (k.agent.previewOnly) return
        val runId = state._runId.value
        val learning = RunLearning(
            k.switches, k.memory, memoryRuntime.skills(), k.catalog,
            extractor = k.memory?.let { MemoryExtractor(k.light ?: k.model) },
            drafter = SkillDrafter(k.model),
            appDrafter = AppKnowledgeDrafter(k.light ?: k.model),
            appDrafts = memoryRuntime.appKnowledge(),
            screenMaps = memoryRuntime.screenMaps(),
            routes = routeStore,
            ids = { UUID.randomUUID().toString() },
            yieldToForeground = { service.taskState.runs.first { !service.hasActiveRuns() } },
        )
        val notes = learning.learn(RunAftermath(
            conversationId, runId, k.agent.taskText ?: goal, end, k.utterances.takeIf { k.memory != null }?.all.orEmpty(), k.dispatcher.savedChanges, k.agent.usedMemoryIds,
            k.dispatcher.definitions().map { it.name }.toSet(), k.dispatcher.index,
            events = { withContext(Dispatchers.IO) { runId?.let { k.runRecords?.events(it) }.orEmpty() } },
            origin = provenance().origin,
            knowledge = k.knowledge,
            outcome = outcome ?: RunOutcome.Unknown,
            noticeTainted = noticeTainted() || k.agent.carriedObserved,
        ))
        if (runId == null || notes.memoryNotes.isEmpty() && notes.usedMemory.isEmpty() && notes.skillNotes.isEmpty()) return
        memoryRuntime.publish(notes)
        withContext(Dispatchers.IO) {
            runCatching {
                conversations.updateTurn(conversationId, runId) { it.copy(memoryNotes = notes.memoryNotes, usedMemory = notes.usedMemory, skillNotes = notes.skillNotes) }
            }.onFailure { EzerLog.w(TAG, "could not save memory notes", it) }
        }
    }

    
    private suspend fun rememberTask() {
        val runId = state._runId.value ?: return
        if (kit()?.switches?.taskMemoryEnabled == false) return
        val events = withContext(Dispatchers.IO) { runCatching { kit()?.runRecords?.events(runId) }.getOrNull() } ?: return
        val labels = ToolLabels()
        val recorded = TaskMemoryRecorder.record(goal, events, System.currentTimeMillis(), UUID.randomUUID().toString(), labels::label) {
            AppLabels.label(service, it)
        } ?: return
        val task = NoticeRuns.summary(recorded, events, noticeTurnInContext = noticeTainted())
        withContext(Dispatchers.IO) {
            runCatching { memoryRuntime.taskMemory().add(task) }
                .onFailure { EzerLog.w(TAG, "task memory not saved", it) }
        }
    }

    
    private suspend fun saveRoute(goal: String, events: List<RunEvent>, tools: ToolIndex) = withContext(Dispatchers.IO) {
        runCatching {
            val route = RouteRecorder.record(goal, events, System.currentTimeMillis(), tools) ?: return@runCatching
            val versions = route.packages.mapNotNull { p ->
                runCatching { service.packageManager.getPackageInfo(p, 0).versionName }.getOrNull()?.let { p to it }
            }.toMap()
            routeStore.putReplacing(route.copy(appVersions = versions))
        }.onFailure { EzerLog.w(TAG, "route not saved", it) }
    }

    private companion object {
        const val TAG = "EzerTask"
    }
}
