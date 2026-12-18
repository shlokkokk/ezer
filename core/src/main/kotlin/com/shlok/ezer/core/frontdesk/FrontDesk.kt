package com.shlok.ezer.core.frontdesk

import com.shlok.ezer.core.agent.TaskState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DeskTaskPhase { Running, Queued, NeedsYou, Done, Failed, Cancelled }

data class DeskStep(val text: String, val atMs: Long)

data class DeskNeed(val prompt: String?, val options: List<String>? = null, val action: ActionKind? = null)

data class DeskTaskView(
    val taskId: String,
    val title: String,
    val state: DeskTaskPhase,
    val line: String?,
    val position: Int?,
    val goal: String? = null,
    val startedAt: Long? = null,
    val steps: List<DeskStep> = emptyList(),
    val need: DeskNeed? = null,
    val updatedAt: Long = 0L,
    
    val jumpTo: String? = null,
)

class FrontDesk(
    private val conversationId: String,
    private val scope: CoroutineScope,
    private val tasks: DeskTaskPort,
    private val ledger: DeskLedger,
    private val policy: ReportPolicy,
    private val sink: DeskSink,
    
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val reports = Channel<DeskReport>(Channel.UNLIMITED)
    private val tracked = HashSet<String>()
    private val views = MutableStateFlow<List<DeskTaskView>>(emptyList())

    private val current = MutableStateFlow<DeskSurface?>(null)
    private val surface: DeskSurface? get() = current.value

    
    val attached: StateFlow<DeskSurface?> = current.asStateFlow()

    
    val active: StateFlow<List<DeskTaskView>> = views.asStateFlow()

    init {
        scope.launch { for (report in reports) deliver(report) }
    }

    
    fun attach(surface: DeskSurface): AutoCloseable {
        current.value = surface
        return AutoCloseable { current.compareAndSet(surface, null) }
    }

    
    fun track(taskId: String, title: String) {
        follow(taskId, title, report = true)
    }

    
    fun tracks(taskId: String): Boolean = synchronized(tracked) { taskId in tracked }

    
    fun answer(taskId: String, words: String): Boolean = tracks(taskId) && tasks.answer(taskId, words)

    
    fun cancel(taskId: String): Boolean = tracks(taskId) && tasks.cancel(taskId)

    
    fun restore(entries: List<DeskTaskEntry>) {
        for (entry in entries) {
            if (ledger.get(entry.taskId) == null) ledger.add(entry)
            follow(entry.taskId, entry.title, report = false)
        }
    }

    
    private fun follow(taskId: String, title: String, report: Boolean) {
        val states = tasks.state(taskId) ?: return
        synchronized(tracked) { if (!tracked.add(taskId)) return }
        val current = states.value
        updateView(taskId, title, current)
        if (!report && current is TaskState.Terminal) return
        scope.launch {
            var previous: TaskState? = if (report) null else current
            var queued = phaseOf(taskId, current) == DeskTaskPhase.Queued
            states.transformWhile { emit(it); it !is TaskState.Terminal }.collect { next ->
                val classified = DeskEvents.classify(taskId, previous, next)
                previous = next
                updateView(taskId, title, next)
                val event = when (classified) {
                    is DeskEvent.Cancelled -> classified.copy(note = tasks.closingNote(taskId, TaskState.Cancelled)?.trim()?.ifBlank { null })
                    is DeskEvent.Failed -> classified.copy(progress = (next as? TaskState.Terminal)?.let { tasks.closingNote(taskId, it) }?.trim()?.ifBlank { null })
                    else -> classified
                }
                val wasQueued = queued
                if (phaseOf(taskId, next) == DeskTaskPhase.Queued) queued = true
                val say = event != null && policy.shouldReport(event) && (event !is DeskEvent.Started || wasQueued)
                if (say) reports.trySend(DeskReport(event!!, title))
            }
        }
    }

    
    private fun phaseOf(taskId: String, state: TaskState): DeskTaskPhase =
        if (state == TaskState.Idle && tasks.queuePosition(taskId) == null) DeskTaskPhase.Running else deskPhaseOf(state)

    private fun updateView(taskId: String, title: String, state: TaskState) {
        val now = clock()
        views.update { list ->
            val phase = phaseOf(taskId, state)
            val line = lineOf(state)
            val old = list.firstOrNull { it.taskId == taskId }
            val moving = phase == DeskTaskPhase.Running || phase == DeskTaskPhase.NeedsYou
            val steps = old?.steps.orEmpty().let { s ->
                if (line != null && moving && s.lastOrNull()?.text != line) s + DeskStep(line, now) else s
            }
            val startedAt = old?.startedAt ?: now.takeIf { phase != DeskTaskPhase.Queued }
            val changed = old == null || old.state != phase || old.line != line
            val view = DeskTaskView(
                taskId, title, phase, line, null,
                goal = old?.goal ?: ledger.get(taskId)?.words?.ifBlank { null },
                startedAt = startedAt, steps = steps, need = needOf(state),
                updatedAt = if (changed) now else old!!.updatedAt,
                jumpTo = (state as? TaskState.Held)?.reason?.takeIf { it.waitingSeat }?.ref,
            )
            val replaced = if (old != null) list.map { if (it.taskId == taskId) view else it } else list + view
            replaced.map { it.copy(position = if (it.state == DeskTaskPhase.Queued) tasks.queuePosition(it.taskId) else null) }
        }
    }

    
    private fun needOf(state: TaskState): DeskNeed? = when (state) {
        is TaskState.WaitingInput -> DeskNeed(state.prompt.trim().ifBlank { null }, state.options?.takeIf { it.isNotEmpty() })
        is TaskState.WaitingConfirmation -> DeskNeed(null, action = ActionKind.Confirm)
        is TaskState.WaitingTakeover -> DeskNeed(state.message.trim().ifBlank { null }, action = ActionKind.Takeover)
        is TaskState.Held -> if (state.reason.needsYou) DeskNeed(state.reason.why.trim().ifBlank { null }, action = ActionKind.Prerequisite) else null
        else -> null
    }

    private suspend fun deliver(report: DeskReport) {
        var interrupted: DeskSurface? = null
        while (true) {
            val target = surface?.takeIf { it !== interrupted }
            if (target == null) {
                record(report)
                return
            }
            try {
                if (!target.deliver(report)) record(report)
                return
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                interrupted = target
            } catch (e: Exception) {
                record(report)
                return
            }
        }
    }

    private suspend fun record(report: DeskReport) {
        try {
            sink.record(conversationId, report)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
        }
    }

    private fun lineOf(state: TaskState): String? = when (state) {
        is TaskState.Running -> deskLine(state.narration)
        is TaskState.Held -> if (state.reason.queued) null else deskLine(state.reason.why)
        is TaskState.WaitingInput -> deskLine(state.prompt)
        is TaskState.WaitingTakeover -> deskLine(state.message)
        is TaskState.Succeeded -> deskLine(state.answer)
        is TaskState.Failed -> deskLine(state.reason)
        else -> null
    }
}

fun deskPhaseOf(state: TaskState): DeskTaskPhase = when (state) {
    TaskState.Idle -> DeskTaskPhase.Queued
    is TaskState.Running -> DeskTaskPhase.Running
    is TaskState.Held -> when {
        state.reason.queued -> DeskTaskPhase.Queued
        state.reason.needsYou -> DeskTaskPhase.NeedsYou
        else -> DeskTaskPhase.Running
    }
    is TaskState.WaitingInput, is TaskState.WaitingConfirmation, is TaskState.WaitingTakeover -> DeskTaskPhase.NeedsYou
    is TaskState.Succeeded -> DeskTaskPhase.Done
    is TaskState.Failed -> DeskTaskPhase.Failed
    TaskState.Cancelled -> DeskTaskPhase.Cancelled
}
