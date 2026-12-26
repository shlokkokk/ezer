package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.run.record.RunEvent
import com.shlok.ezer.core.engine.run.record.RunSink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class RunEventBus : RunSink {
    private val lock = Any()
    private val sinks = ArrayList<RunSink>()

    fun subscribe(sink: RunSink): AutoCloseable {
        synchronized(lock) {
            sinks.add(sink)
        }
        return AutoCloseable {
            synchronized(lock) {
                sinks.remove(sink)
            }
        }
    }

    override fun event(event: RunEvent) {
        val snapshot = synchronized(lock) { sinks.toList() }
        for (sink in snapshot) {
            sink.event(event)
        }
    }

    override fun media(id: Int, bytes: ByteArray) {
        val snapshot = synchronized(lock) { sinks.toList() }
        for (sink in snapshot) {
            sink.media(id, bytes)
        }
    }
}

class RunHandle(
    val spec: RunSpec,
    private val inbox: RunInbox,
    val events: RunEventBus,
    private val _phase: MutableStateFlow<RunPhase>,
    private val done: CompletableDeferred<TaskState>,
) {
    val id: RunId get() = spec.id
    val phase: StateFlow<RunPhase> = _phase.asStateFlow()

    suspend fun send(input: RunInput): InputReceipt = inbox.send(input)

    fun cancel(): InputReceipt = inbox.cancel()

    suspend fun await(): TaskState = done.await()

    fun nextTaskMessages(): List<RunInbox.UserSteer> = inbox.nextTaskMessages()
}

fun phaseFor(state: TaskState, activeAskId: String? = null): RunPhase = when (state) {
    TaskState.Idle -> RunPhase.Preparing
    is TaskState.Running -> RunPhase.Running
    is TaskState.WaitingInput,
    is TaskState.WaitingConfirmation,
    is TaskState.WaitingTakeover -> RunPhase.WaitingUser(activeAskId)
    is TaskState.Held -> RunPhase.Paused(state.reason.code)
    is TaskState.Terminal -> RunPhase.Finishing
}

fun startRun(
    scope: CoroutineScope,
    spec: RunSpec,
    stateFlow: StateFlow<TaskState>? = null,
    activeAskId: () -> String? = { null },
    events: RunEventBus = RunEventBus(),
    runner: suspend (RunSpec, RunInbox) -> TaskState,
): RunHandle {
    val inbox = RunInbox()
    val phase = MutableStateFlow<RunPhase>(RunPhase.Queued)
    val done = CompletableDeferred<TaskState>()
    val handle = RunHandle(spec, inbox, events, phase, done)

    scope.launch {
        phase.value = RunPhase.Preparing
        val watch = stateFlow?.let { flow ->
            launch {
                flow.collect { taskState ->
                    val current = phase.value
                    if (current != RunPhase.Ended && current != RunPhase.Interrupted) {
                        phase.value = phaseFor(taskState, activeAskId())
                    }
                }
            }
        }
        try {
            val result = runner(spec, inbox)
            phase.value = RunPhase.Ended
            done.complete(result)
        } catch (e: CancellationException) {
            if (inbox.wasCancelled) {
                phase.value = RunPhase.Ended
                done.complete(TaskState.Cancelled)
            } else {
                phase.value = RunPhase.Interrupted
                done.completeExceptionally(e)
            }
        } catch (t: Throwable) {
            phase.value = RunPhase.Interrupted
            done.completeExceptionally(t)
        } finally {
            watch?.cancel()
            inbox.close()
            if (phase.value != RunPhase.Interrupted) {
                phase.value = RunPhase.Ended
            }
        }
    }

    return handle
}
