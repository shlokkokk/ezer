package com.shlok.ezer.chat.ui

import com.shlok.ezer.chat.BranchWorkspace
import com.shlok.ezer.chat.ChatReduce
import com.shlok.ezer.chat.DeskLine
import com.shlok.ezer.chat.DeskReports
import com.shlok.ezer.chat.DeskTurnSink
import com.shlok.ezer.chat.DeskTurns
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.chat.RetryAttachmentStatus
import com.shlok.ezer.chat.TaskOutput
import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.engine.frontdesk.DeskBrain
import com.shlok.ezer.core.engine.frontdesk.DeskEvent
import com.shlok.ezer.core.engine.frontdesk.DeskReport
import com.shlok.ezer.core.engine.frontdesk.DeskSurface
import com.shlok.ezer.core.engine.frontdesk.DeskToolExecutor
import com.shlok.ezer.core.engine.frontdesk.DeskTools
import com.shlok.ezer.core.engine.frontdesk.DeskWords
import com.shlok.ezer.core.engine.frontdesk.FrontDesk
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.settings.Problem
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.strings.data
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

class DeskChatDeps(
    
    val desk: (conversationId: String) -> FrontDesk,
    
    val executor: (conversationId: String, words: DeskWords) -> DeskToolExecutor,
    
    val brain: (conversationId: String, mainOverride: ModelChoice?) -> DeskBrain?,
    
    val title: suspend (conversationId: String, first: String) -> Unit = { _, _ -> },
    
    val turns: DeskTurns? = null,
)

internal class ChatDesk(private val vm: ChatViewModel, private val session: ChatSession, private val deps: DeskChatDeps) {
    private val _ui = session._ui
    private val turns = deps.turns ?: DeskTurns(vm.store, deps.executor, deps.title, vm.scope, vm.io)
    private val lines = HashMap<String, DeskChatOps>()
    private val shown = MutableStateFlow(false)
    private val children = ConcurrentHashMap<String, Boolean>()

    
    fun pageShown(value: Boolean) {
        shown.value = value
    }

    
    fun showing(conversationId: String) = shown.value && _ui.value.conversationId == conversationId

    
    fun handles(conversationId: String?): Boolean =
        conversationId == null || !children.getOrPut(conversationId) { vm.store.deskParent(conversationId) != null }

    
    fun line(conversationId: String): DeskChatOps {
        val epoch = vm.store.epoch(conversationId)
        return synchronized(lines) {
            lines[conversationId]?.takeIf { it.epoch == epoch }
                ?: DeskChatOps(conversationId, vm, session, deps, this, turns.line(conversationId)).also { lines[conversationId] = it }
        }
    }

    
    fun answer(taskId: String, words: String) {
        val id = _ui.value.conversationId ?: return
        vm.scope.launch(vm.io) { deps.desk(id).answer(taskId, words) }
    }

    
    fun cancel(taskId: String) {
        val id = _ui.value.conversationId ?: return
        vm.scope.launch(vm.io) { deps.desk(id).cancel(taskId) }
    }

    
    fun stopAll() {
        val id = _ui.value.conversationId ?: return
        line(id).stopReplies()
        _ui.value.deskTasks.forEach { cancel(it.taskId) }
    }

    fun start() {
        vm.scope.launch {
            combine(_ui.map { it.conversationId }.distinctUntilChanged(), shown) { id, s -> id to s }
                .distinctUntilChanged()
                .collectLatest { (id, s) -> if (id != null) follow(id, s) }
        }
        vm.scope.launch(vm.io) {
            vm.store.deletions.collect { id ->
                children.remove(id)
                val line = synchronized(lines) { lines[id] }
                if (line != null && line.epoch != vm.store.epoch(id)) synchronized(lines) { if (lines[id] === line) lines.remove(id) }
            }
        }
    }

    private suspend fun follow(id: String, attach: Boolean) = coroutineScope {
        if (!withContext(vm.io) { handles(id) }) return@coroutineScope
        val desk = withContext(vm.io) { deps.desk(id) }
        val surface = line(id)
        var handle: AutoCloseable? = null
        try {
            if (attach) launch { desk.attached.collect { if (it == null) handle = desk.attach(surface) } }
            combine(desk.active, _ui) { views, _ -> views }.collect { views ->
                _ui.update { if (it.conversationId == id && it.deskTasks != views) it.copy(deskTasks = views) else it }
            }
        } finally {
            handle?.close()
        }
    }
}

internal class DeskChatOps(
    private val conversationId: String,
    private val vm: ChatViewModel,
    session: ChatSession,
    private val deps: DeskChatDeps,
    private val page: ChatDesk,
    private val line: DeskLine,
) : DeskSurface {
    private val _ui = session._ui

    
    val epoch: Long get() = line.epoch

    
    private val replies = java.util.concurrent.ConcurrentHashMap.newKeySet<Job>()

    private class Stopped : CancellationException("Chat stopped")

    
    fun stopReplies() { replies.toList().forEach { it.cancel(Stopped()) } }

    private fun <T : Job> tracked(job: T): T = job.also {
        replies += job
        job.invokeOnCompletion { replies -= job }
    }

    
    fun trackAttachmentImport(job: Job) { tracked(job) }

    
    fun send(
        text: String,
        editHistory: List<String> = emptyList(),
        beforeSend: ((Turn?) -> Boolean)? = null,
    ): Boolean {
        val brain = deps.brain(conversationId, vm.effectiveMainModelChoice(conversationId))
        if (brain == null) {
            _ui.update { it.copy(blocked = listOf(Problem.NoModel)) }
            return false
        }
        val runId = newRunId()
        val startedAt = vm.clock()
        val asked = Turn(text, "", DeskTurn.STATUS, runId = runId, atMs = startedAt, editHistory = editHistory)
        if (beforeSend?.invoke(asked) == false) return false
        line.remember(text)
        vm.flushPendingMainModel(conversationId)
        line.name(text)
        val row = Exchange(
            text,
            emptyList(),
            ExchangeStatus.Working,
            live = true,
            runId = runId,
            startedAt = startedAt,
            deskReply = "",
            editHistory = editHistory,
        )
        _ui.update {
            if (it.conversationId != null && it.conversationId != conversationId) it
            else it.copy(conversationId = conversationId, exchanges = it.exchanges + row, blocked = null)
        }
        val job = vm.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val replyContext = currentCoroutineContext()
            withContext(NonCancellable) {
                if (beforeSend == null) line.open(asked)
                line.queue.withLock {
                    var answering = false
                    try {
                        withContext(replyContext) {
                            answering = true
                            answer(brain, text, runId, startedAt)
                        }
                    } catch (e: CancellationException) {
                        if (!answering) {
                            save(asked)
                        }
                        throw e
                    }
                }
            }
        }
        replies += job
        job.invokeOnCompletion { cause ->
            replies -= job
            if (cause != null) update(runId) { if (it.status == ExchangeStatus.Working) it.copy(status = ExchangeStatus.Done(it.deskReply.orEmpty(), null)) else it }
        }
        return true
    }

    
    fun sendFiles(text: String, goal: String, files: List<Pair<String, Long>>, title: String, editHistory: List<String> = emptyList()) {
        val typed = line.remember(text)
        vm.flushPendingMainModel(conversationId)
        line.name(text)
        val runId = newRunId()
        val startedAt = vm.clock()
        val row = Exchange(goal, emptyList(), ExchangeStatus.Working, live = true, runId = runId, startedAt = startedAt, deskReply = "",
            editHistory = editHistory)
        _ui.update {
            if (it.conversationId != null && it.conversationId != conversationId) it
            else it.copy(conversationId = conversationId, exchanges = it.exchanges + row, blocked = null)
        }
        tracked(vm.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var tasks = emptyList<String>()
            var failure: String? = null
            try {
                withContext(NonCancellable) { line.open(Turn(goal, "", DeskTurn.STATUS, runId = runId, atMs = startedAt)) }
                currentCoroutineContext().ensureActive()
                val (dispatched, reason) = line.dispatchFiles(typed, title) { child -> copyFiles(child, files)?.let { ChatReduce.withAttachments(text, it) } }
                failure = reason
                tasks = dispatched
            } finally {
                withContext(NonCancellable) {
                    update(runId) { it.copy(deskTasks = tasks, status = failure?.let(ExchangeStatus::Failed) ?: ExchangeStatus.Done("", null)) }
                    line.queue.withLock { save(Turn(goal, "", DeskTurn.STATUS, note = failure, runId = runId, atMs = startedAt, deskTasks = tasks)) }
                }
            }
        })
    }

    
    private suspend fun copyFiles(child: String, files: List<Pair<String, Long>>): List<Pair<String, Long>>? {
        val workspace = vm.branchWorkspace ?: return null
        val maxBytes = maxOf(BranchWorkspace.DEFAULT_MAX_BYTES, files.sumOf { it.second })
        val copied = workspace.copyInboxForRetry(conversationId, child, files.map { it.first }, maxBytes)
        if (copied.size != files.size || copied.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) return null
        return copied.map { it.path to it.sizeBytes!! }
    }

    
    override suspend fun deliver(report: DeskReport): Boolean {
        if (!page.showing(conversationId)) return false
        when (val event = report.event) {
            is DeskEvent.Started, is DeskEvent.Queued, is DeskEvent.Progress,
            is DeskEvent.NeedsAnswer, is DeskEvent.NeedsAction -> return true
            is DeskEvent.Succeeded -> return line.queue.withLock { result(event.taskId, DeskReports.rowText(report).orEmpty()) }
            is DeskEvent.Cancelled -> return event.note?.let { note -> line.queue.withLock { result(event.taskId, note) } } ?: true
            else -> Unit
        }
        return supervisorScope {
            var kept = false
            val reply = tracked(async(start = CoroutineStart.LAZY) { notice(report) { kept = true } })
            try {
                reply.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (e is Stopped) kept else throw e
            }
        }
    }

    
    private suspend fun notice(report: DeskReport, kept: () -> Unit): Boolean {
        val brain = deps.brain(conversationId, vm.effectiveMainModelChoice(conversationId)) ?: return false
        return line.queue.withLock {
            if (!page.showing(conversationId)) return@withLock false
            val taskId = report.event.taskId
            val runId = newRunId()
            val startedAt = vm.clock()
            _ui.update {
                if (it.conversationId != conversationId) it
                else it.copy(exchanges = it.exchanges + Exchange("", emptyList(), ExchangeStatus.Working, live = true, runId = runId,
                    startedAt = startedAt, deskReply = "", deskTasks = listOf(taskId)))
            }
            val reply = StringBuilder()
            val tasks = mutableListOf(taskId)
            try {
                line.notice(brain, noticeText(report), taskId, reply, tasks, sink(runId))
            } catch (e: CancellationException) {
                val text = reply.toString()
                if (e is Stopped && text.isNotBlank()) {
                    withContext(NonCancellable) {
                        update(runId) { it.copy(deskReply = text, status = ExchangeStatus.Done(text, null)) }
                        save(Turn("", text, DeskTurn.REPORT_STATUS, runId = runId, atMs = startedAt, deskTasks = tasks))
                    }
                    kept()
                } else remove(runId)
                throw e
            } catch (e: Throwable) {
                remove(runId)
                throw e
            }
            val text = reply.toString()
            if (text.isBlank() && tasks.size == 1) {
                remove(runId)
                return@withLock false
            }
            kept()
            withContext(NonCancellable) {
                val output = line.taskOutput(taskId)
                update(runId) { it.copy(deskReply = text, status = ExchangeStatus.Done(text, null), files = output.files, miniapps = output.miniapps,
                    photos = output.photos, videos = output.videos) }
                autoRead(runId)
                save(Turn("", text, DeskTurn.REPORT_STATUS, runId = runId, atMs = startedAt, deskTasks = tasks, miniapps = output.miniapps,
                    photos = output.photos, videos = output.videos), output.files)
            }
            true
        }
    }

    
    private suspend fun result(taskId: String, text: String): Boolean {
        if (!page.showing(conversationId) || text.isBlank()) return false
        val runId = newRunId()
        val at = vm.clock()
        _ui.update {
            if (it.conversationId != conversationId) it
            else it.copy(exchanges = it.exchanges + Exchange("", emptyList(), ExchangeStatus.Done(text, null), live = true, runId = runId,
                startedAt = at, deskReply = text, deskTasks = listOf(taskId)))
        }
        autoRead(runId)
        withContext(NonCancellable) {
            val output = line.taskOutput(taskId)
            if (output != TaskOutput()) update(runId) {
                it.copy(files = output.files, miniapps = output.miniapps, photos = output.photos, videos = output.videos)
            }
            save(Turn("", text, DeskTurn.REPORT_STATUS, runId = runId, atMs = at, deskTasks = listOf(taskId), miniapps = output.miniapps,
                photos = output.photos, videos = output.videos), output.files)
        }
        return true
    }

    private suspend fun answer(brain: DeskBrain, text: String, runId: String, startedAt: Long) {
        line.reply(brain, text, runId, startedAt, sink(runId))
    }

    
    private fun sink(runId: String) = object : DeskTurnSink {
        override suspend fun said(now: String) {
            update(runId) { it.copy(deskReply = now) }
        }

        override fun dispatched(taskId: String) {
            update(runId) { it.copy(deskTasks = it.deskTasks + taskId) }
        }

        override fun handled(tool: String, taskId: String?) {
            toolLabel(tool, taskId)?.let { label -> update(runId) { it.copy(deskTool = label) } }
        }

        override fun finished(spoken: String, failure: String?, stopped: Boolean) {
            update(runId) { it.copy(deskReply = spoken, status = failure?.let(ExchangeStatus::Failed) ?: ExchangeStatus.Done(spoken, null)) }
            if (!stopped) autoRead(runId)
        }

        override fun unsaved() = markUnsaved(runId)
    }

    
    private fun noticeText(report: DeskReport): String {
        val head = "task_id ${report.event.taskId} · " + S.data.deskReportLine(title = report.title, result = DeskReports.line(report.event))
        val progress = (report.event as? DeskEvent.Failed)?.progress ?: return head
        return head + "\n" + progress
    }

    
    private fun toolLabel(name: String, taskId: String?): String? {
        val title = _ui.value.deskTasks.firstOrNull { it.taskId == taskId }?.title.orEmpty()
        return when (name) {
            DeskTools.ADD -> S.chat.deskToolAdded(title = title)
            DeskTools.ANSWER -> S.chat.deskToolAnswered(title = title)
            DeskTools.CANCEL -> S.chat.deskToolCancelled(title = title)
            else -> null
        }
    }

    private suspend fun save(turn: Turn, files: List<SharedFile> = emptyList()) {
        if (!line.persist(turn, files)) turn.runId?.let(::markUnsaved)
    }

    private fun markUnsaved(runId: String) = update(runId) {
        if (it.status is ExchangeStatus.Failed) it else it.copy(status = ExchangeStatus.Failed(S.chat.notSaved))
    }

    private fun update(runId: String, change: (Exchange) -> Exchange) = _ui.update { ui ->
        if (ui.conversationId != conversationId) ui
        else ui.copy(exchanges = ui.exchanges.map { if (it.runId == runId) change(it) else it })
    }

    
    private fun autoRead(runId: String) {
        vm.scope.launch {
            val ui = _ui.value
            if (ui.conversationId != conversationId) return@launch
            ui.exchanges.firstOrNull { it.runId == runId && !it.deskReply.isNullOrBlank() }?.let(vm.live::maybeAutoRead)
        }
    }

    private fun remove(runId: String) = _ui.update { ui ->
        if (ui.conversationId != conversationId) ui else ui.copy(exchanges = ui.exchanges.filterNot { it.runId == runId })
    }

    private fun newRunId() = DeskTurn.RUN_PREFIX + UUID.randomUUID()

    companion object {
        
        const val RUN_PREFIX = DeskTurn.RUN_PREFIX
    }
}
