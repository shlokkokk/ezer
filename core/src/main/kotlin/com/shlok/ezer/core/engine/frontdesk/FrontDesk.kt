package com.shlok.ezer.core.engine.frontdesk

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

/** A task as its card shows it. */
enum class DeskTaskPhase { Running, Queued, NeedsYou, Done, Failed, Cancelled }

data class DeskStep(val text: String, val atMs: Long)

/** What a task waits for. [prompt] is null when the card has its own words for the [action]. */
data class DeskNeed(val prompt: String?, val options: List<String>? = null, val action: ActionKind? = null)

data class DeskTaskView(
    val taskId: String,
    val title: String,
    val state: DeskTaskPhase,
    /** What it does now, or how it ended. */
    val line: String? = null,
    /** Its place among the tasks that wait. */
    val position: Int? = null,
    val goal: String? = null,
    val startedAt: Long? = null,
    /** The latest steps, see [FrontDesk.MAX_STEPS]. */
    val steps: List<DeskStep> = emptyList(),
    /** How many steps came before those. */
    val stepsBefore: Int = 0,
    val need: DeskNeed? = null,
    val updatedAt: Long = 0L,
    /** The conversation it waits for. */
    val jumpTo: String? = null,
)

/** Follows the tasks of one conversation: keeps their cards current and passes news on to where the user is. */
class FrontDesk(
    private val conversationId: String,
    private val scope: CoroutineScope,
    private val tasks: DeskTaskPort,
    private val ledger: DeskLedger,
    private val policy: ReportPolicy,
    private val sink: DeskSink,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val followed = HashSet<String>()
    private val cards = MutableStateFlow(emptyList<DeskTaskView>())
    private val surface = MutableStateFlow<DeskSurface?>(null)

    /** One after the other: a call can only say one thing at a time. */
    private val news = Channel<DeskReport>(Channel.UNLIMITED)

    val active: StateFlow<List<DeskTaskView>> = cards.asStateFlow()
    val attached: StateFlow<DeskSurface?> = surface.asStateFlow()

    init {
        scope.launch { for (report in news) deliver(report) }
    }

    /** News goes to [surface] from now on, until it is closed or another one takes its place. */
    fun attach(surface: DeskSurface): AutoCloseable {
        this.surface.value = surface
        return AutoCloseable { this.surface.compareAndSet(surface, null) }
    }

    fun tracks(taskId: String): Boolean = synchronized(followed) { taskId in followed }

    fun answer(taskId: String, words: String): Boolean = tracks(taskId) && tasks.answer(taskId, words)

    fun cancel(taskId: String): Boolean = tracks(taskId) && tasks.cancel(taskId)

    /** Follows a task that was just started. */
    fun track(taskId: String, title: String) = follow(taskId, title, new = true)

    /** Follows the tasks of an earlier start of the app. What they are at now is no news. */
    fun restore(entries: List<DeskTaskEntry>) {
        for (entry in entries) {
            if (ledger.get(entry.taskId) == null) ledger.add(entry)
            follow(entry.taskId, entry.title, new = false)
        }
    }

    private fun follow(taskId: String, title: String, new: Boolean) {
        val states = tasks.state(taskId) ?: return
        if (!synchronized(followed) { followed.add(taskId) }) return
        val atFirst = states.value
        show(taskId, title, atFirst)
        if (!new && atFirst is TaskState.Terminal) return
        scope.launch {
            var before = if (new) null else atFirst
            var waited = phaseOf(taskId, atFirst) == DeskTaskPhase.Queued
            states.transformWhile { emit(it); it !is TaskState.Terminal }.collect { state ->
                show(taskId, title, state)
                val event = DeskEvents.classify(taskId, before, state)
                before = state
                if (event != null) {
                    val told = withNote(event, state)
                    // The assistant has just said that it starts, so the start is news only after a wait. The policy hears of it in any case:
                    // the first step a moment later is not worth another message.
                    if (policy.shouldReport(told) && (told !is DeskEvent.Started || waited)) news.trySend(DeskReport(told, title))
                }
                if (phaseOf(taskId, state) == DeskTaskPhase.Queued) waited = true
            }
        }
    }

    /** How far a task came that ended early. */
    private suspend fun withNote(event: DeskEvent, state: TaskState): DeskEvent {
        if (state !is TaskState.Terminal || event !is DeskEvent.Cancelled && event !is DeskEvent.Failed) return event
        val note = try {
            tasks.closingNote(event.taskId, state)?.trim()?.ifEmpty { null }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // That it ended is told in any case.
            null
        }
        return when (event) {
            is DeskEvent.Cancelled -> event.copy(note = note)
            is DeskEvent.Failed -> event.copy(progress = note)
            else -> event
        }
    }

    // Passing on

    private suspend fun deliver(report: DeskReport) {
        var gone: DeskSurface? = null
        while (true) {
            val to = surface.value?.takeIf { it !== gone } ?: break
            try {
                if (to.deliver(report)) return
                break
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                // The surface was closed while it had the news. Another one may be there by now.
                gone = to
            } catch (e: Exception) {
                break
            }
        }
        try {
            sink.record(conversationId, report)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The card still tells it.
        }
    }

    // Cards

    /** A task that waits for nothing and has no place in the queue is about to run. */
    private fun phaseOf(taskId: String, state: TaskState): DeskTaskPhase =
        if (state == TaskState.Idle && tasks.queuePosition(taskId) == null) DeskTaskPhase.Running else deskPhaseOf(state)

    private fun show(taskId: String, title: String, state: TaskState) = cards.update { all ->
        val before = all.find { it.taskId == taskId }
        val card = card(before, taskId, title, state)
        // When one starts, all others move up.
        (if (before == null) all + card else all.map { if (it === before) card else it }).map {
            it.copy(position = if (it.state == DeskTaskPhase.Queued) tasks.queuePosition(it.taskId) else null)
        }
    }

    private fun card(before: DeskTaskView?, taskId: String, title: String, state: TaskState): DeskTaskView {
        val now = clock()
        val phase = phaseOf(taskId, state)
        val line = lineOf(state)
        val underWay = phase == DeskTaskPhase.Running || phase == DeskTaskPhase.NeedsYou
        val old = before?.steps.orEmpty()
        val all = if (underWay && line != null && line != old.lastOrNull()?.text) old + DeskStep(line, now) else old
        val steps = if (all.size > MAX_STEPS) all.takeLast(MAX_STEPS) else all
        return DeskTaskView(
            taskId = taskId,
            title = title,
            state = phase,
            line = line,
            goal = before?.goal ?: ledger.get(taskId)?.words?.ifBlank { null },
            startedAt = before?.startedAt ?: if (phase == DeskTaskPhase.Queued) null else now,
            steps = steps,
            stepsBefore = (before?.stepsBefore ?: 0) + all.size - steps.size,
            need = needOf(state),
            updatedAt = if (before != null && before.state == phase && before.line == line) before.updatedAt else now,
            jumpTo = (state as? TaskState.Held)?.reason?.takeIf { it.waitingSeat }?.ref,
        )
    }

    private fun lineOf(state: TaskState): String? = when (state) {
        is TaskState.Running -> deskLine(state.narration)
        is TaskState.Held -> if (state.reason.queued) null else deskLine(state.reason.why)
        is TaskState.WaitingInput -> deskLine(state.prompt)
        is TaskState.WaitingTakeover -> deskLine(state.message)
        is TaskState.Succeeded -> deskLine(state.answer)
        is TaskState.Failed -> deskLine(state.reason)
        TaskState.Idle, is TaskState.WaitingConfirmation, TaskState.Cancelled -> null
    }

    private fun needOf(state: TaskState): DeskNeed? {
        fun prompt(s: String) = s.trim().ifEmpty { null }
        return when (state) {
            is TaskState.WaitingInput -> DeskNeed(prompt(state.prompt), state.options?.ifEmpty { null })
            is TaskState.WaitingConfirmation -> DeskNeed(null, action = ActionKind.Confirm)
            is TaskState.WaitingTakeover -> DeskNeed(prompt(state.message), action = ActionKind.Takeover)
            is TaskState.Held -> if (state.reason.needsYou) DeskNeed(prompt(state.reason.why), action = ActionKind.Prerequisite) else null
            else -> null
        }
    }

    companion object {
        /** A card keeps this many steps. A task can run for hours. */
        const val MAX_STEPS = 200
    }
}

fun deskPhaseOf(state: TaskState): DeskTaskPhase = when (state) {
    TaskState.Idle -> DeskTaskPhase.Queued
    is TaskState.Running -> DeskTaskPhase.Running
    is TaskState.Held -> if (state.reason.queued) DeskTaskPhase.Queued else if (state.reason.needsYou) DeskTaskPhase.NeedsYou else DeskTaskPhase.Running
    is TaskState.WaitingInput, is TaskState.WaitingConfirmation, is TaskState.WaitingTakeover -> DeskTaskPhase.NeedsYou
    is TaskState.Succeeded -> DeskTaskPhase.Done
    is TaskState.Failed -> DeskTaskPhase.Failed
    TaskState.Cancelled -> DeskTaskPhase.Cancelled
}
