package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.agent.TaskState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class DeskTaskPhase {
    Running,
    Queued,
    NeedsYou,
    Done,
    Failed,
    Cancelled,
}

data class DeskStep(
    val text: String,
    val atMs: Long,
)

data class DeskNeed(
    val prompt: String?,
    val options: List<String>? = null,
    val action: ActionKind? = null,
)

data class DeskTaskView(
    val taskId: String,
    val title: String,
    val state: DeskTaskPhase,
    val line: String? = null,
    val position: Int? = null,
    val goal: String? = null,
    val startedAt: Long? = null,
    val steps: List<DeskStep> = emptyList(),
    val need: DeskNeed? = null,
    val updatedAt: Long = 0L,
    val jumpTo: String? = null,
)

fun deskPhaseOf(state: TaskState): DeskTaskPhase = when (state) {
    is TaskState.Idle -> DeskTaskPhase.Queued
    is TaskState.Running -> DeskTaskPhase.Running
    is TaskState.Held -> when {
        state.reason.queued -> DeskTaskPhase.Queued
        state.reason.waitingSeat -> DeskTaskPhase.Running
        else -> DeskTaskPhase.NeedsYou
    }
    is TaskState.WaitingInput, is TaskState.WaitingConfirmation, is TaskState.WaitingTakeover -> DeskTaskPhase.NeedsYou
    is TaskState.Succeeded -> DeskTaskPhase.Done
    is TaskState.Failed -> DeskTaskPhase.Failed
    is TaskState.Cancelled -> DeskTaskPhase.Cancelled
}

class FrontDesk(
    private val conversationId: String,
    private val scope: CoroutineScope,
    private val tasks: DeskTaskPort,
    private val ledger: DeskLedger,
    private val policy: ReportPolicy,
    private val sink: DeskSink,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _attached = MutableStateFlow<DeskSurface?>(null)
    val attached: StateFlow<DeskSurface?> = _attached.asStateFlow()

    private val _active = MutableStateFlow<List<DeskTaskView>>(emptyList())
    val active: StateFlow<List<DeskTaskView>> = _active.asStateFlow()

    private val tracked = HashMap<String, Job>()
    private val stepTotals = HashMap<String, Int>()
    private val reports = Channel<DeskReport>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (report in reports) {
                deliver(report)
            }
        }
    }

    fun attach(surface: DeskSurface): AutoCloseable {
        _attached.value = surface
        return AutoCloseable {
            _attached.compareAndSet(surface, null)
        }
    }

    fun track(taskId: String, title: String) {
        follow(taskId, title, reportImmediate = true)
    }

    fun tracks(taskId: String): Boolean = synchronized(tracked) {
        taskId in tracked
    }

    fun answer(taskId: String, words: String): Boolean = tasks.answer(taskId, words)

    fun cancel(taskId: String): Boolean = tasks.cancel(taskId)

    fun restore(entries: List<DeskTaskEntry>) {
        for (entry in entries) {
            if (ledger.get(entry.taskId) == null) {
                ledger.add(entry)
            }
            val current = tasks.state(entry.taskId)?.value
            if (current != null && current is TaskState.Terminal) {
                updateView(entry.taskId, entry.title, current)
            } else {
                follow(entry.taskId, entry.title, reportImmediate = false)
            }
        }
    }

    /** Monotonic count of unique running steps observed for each task, unaffected by [MAX_STEPS] trimming. */
    fun stepCounts(): Map<String, Int> = synchronized(stepTotals) {
        HashMap(stepTotals)
    }

    private fun follow(taskId: String, title: String, reportImmediate: Boolean) {
        val stateFlow = tasks.state(taskId) ?: return
        updateView(taskId, title, stateFlow.value)
        synchronized(tracked) {
            if (taskId in tracked) return
            val job = scope.launch {
                var previous: TaskState? = null
                var wasQueued = false
                var firstEmission = true
                stateFlow.collect { next ->
                    updateView(taskId, title, next)
                    val phase = phaseOf(taskId, next)
                    if (phase == DeskTaskPhase.Queued) {
                        wasQueued = true
                    }
                    val shouldClassify = reportImmediate || !firstEmission
                    firstEmission = false
                    if (shouldClassify) {
                        val rawEvent = DeskEvents.classify(taskId, previous, next)
                        val event = enrichTerminal(taskId, rawEvent, next)
                        // Guard policy.shouldReport so suppressed Started does not start the 90s progress quiet window.
                        val say = event != null && (event !is DeskEvent.Started || wasQueued) && policy.shouldReport(event)
                        if (say && event != null) {
                            reports.trySend(DeskReport(event, title))
                        }
                        if (event is DeskEvent.Started && wasQueued) {
                            wasQueued = false
                        }
                    }
                    previous = next
                }
            }
            tracked[taskId] = job
            job.invokeOnCompletion {
                synchronized(tracked) {
                    if (tracked[taskId] === job) tracked.remove(taskId)
                }
            }
        }
    }

    private suspend fun enrichTerminal(taskId: String, event: DeskEvent?, state: TaskState): DeskEvent? {
        if (event == null || state !is TaskState.Terminal) return event
        val note = try {
            tasks.closingNote(taskId, state)?.takeIf { it.isNotBlank() }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }
        return when (event) {
            is DeskEvent.Cancelled -> event.copy(note = note)
            is DeskEvent.Failed -> event.copy(progress = note ?: event.progress)
            else -> event
        }
    }

    private fun phaseOf(taskId: String, state: TaskState): DeskTaskPhase =
        if (state is TaskState.Idle && tasks.queuePosition(taskId) == null) {
            DeskTaskPhase.Running
        } else {
            deskPhaseOf(state)
        }

    private fun updateView(taskId: String, title: String, state: TaskState) {
        val now = clock()
        val phase = phaseOf(taskId, state)
        val pos = if (phase == DeskTaskPhase.Queued) tasks.queuePosition(taskId) else null
        val line = when (state) {
            is TaskState.Running -> deskLine(state.narration) ?: deskLine(state.note)
            is TaskState.Succeeded -> deskLine(state.answer)
            is TaskState.Failed -> deskLine(state.reason)
            is TaskState.Held -> deskLine(state.reason.why)
            else -> null
        }
        val need = when (state) {
            is TaskState.WaitingInput -> DeskNeed(state.prompt, state.options, null)
            is TaskState.WaitingConfirmation -> {
                val r = state.request
                val prompt = listOfNotNull(
                    r.action.name,
                    r.target.takeIf { it.isNotBlank() },
                    r.content.takeIf { it.isNotBlank() },
                    r.amount?.takeIf { it.isNotBlank() },
                ).joinToString(" - ")
                DeskNeed(prompt, null, ActionKind.Confirm)
            }
            is TaskState.WaitingTakeover -> DeskNeed(state.message, null, ActionKind.Takeover)
            is TaskState.Held -> if (state.reason.needsYou && !state.reason.queued && !state.reason.waitingSeat) {
                DeskNeed(state.reason.why, null, ActionKind.Prerequisite)
            } else {
                null
            }
            else -> null
        }
        var stepAdded = false
        _active.update { current ->
            stepAdded = false
            val idx = current.indexOfFirst { it.taskId == taskId }
            val existing = if (idx >= 0) current[idx] else null
            val previousSteps = existing?.steps.orEmpty()
            val steps = buildSteps(previousSteps, line, state is TaskState.Running, now)
            stepAdded = steps !== previousSteps
            val updated = DeskTaskView(
                taskId = taskId,
                title = title,
                state = phase,
                line = line ?: existing?.line,
                position = pos,
                goal = existing?.goal ?: ledger.get(taskId)?.words,
                startedAt = existing?.startedAt ?: if (phase == DeskTaskPhase.Running) now else null,
                steps = steps,
                need = need,
                updatedAt = now,
                jumpTo = existing?.jumpTo ?: tasks.followedTaskOf(taskId),
            )
            if (idx >= 0) {
                current.toMutableList().apply { this[idx] = updated }
            } else {
                current + updated
            }
        }
        if (stepAdded) {
            synchronized(stepTotals) {
                stepTotals[taskId] = (stepTotals[taskId] ?: 0) + 1
            }
        }
    }

    private fun buildSteps(existing: List<DeskStep>, line: String?, running: Boolean, now: Long): List<DeskStep> {
        if (!running || line.isNullOrBlank()) return existing
        if (existing.lastOrNull()?.text == line) return existing
        val appended = existing + DeskStep(line, now)
        return if (appended.size <= MAX_STEPS) appended else appended.takeLast(MAX_STEPS)
    }

    private suspend fun deliver(report: DeskReport) {
        val surface = _attached.value
        if (surface == null) {
            record(report)
            return
        }
        val delivered = try {
            surface.deliver(report)
        } catch (ce: CancellationException) {
            if (!scope.isActive) throw ce
            val next = _attached.value
            if (next != null && next !== surface) {
                try {
                    next.deliver(report)
                } catch (ce2: CancellationException) {
                    if (!scope.isActive) throw ce2
                    false
                } catch (_: Exception) {
                    false
                }
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
        if (!delivered) {
            record(report)
        }
    }

    private suspend fun record(report: DeskReport) {
        try {
            sink.record(conversationId, report)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            // Best-effort persistence on fallback sink.
        }
    }

    companion object {
        const val MAX_STEPS = 50
    }
}
