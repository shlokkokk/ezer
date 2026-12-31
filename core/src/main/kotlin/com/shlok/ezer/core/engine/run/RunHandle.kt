package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.run.InputReceipt
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunInput
import com.shlok.ezer.core.run.RunPhase
import com.shlok.ezer.core.run.RunSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A task that was started, for whoever started it. */
class RunHandle internal constructor(val spec: RunSpec, val events: RunEventBus) {
    internal val inbox = RunInbox()
    internal val phases = MutableStateFlow<RunPhase>(RunPhase.Queued)
    internal val end = CompletableDeferred<TaskState>()

    val id: RunId get() = spec.id
    val phase: StateFlow<RunPhase> = phases.asStateFlow()

    suspend fun send(input: RunInput): InputReceipt = inbox.send(input)
    fun cancel(): InputReceipt = inbox.cancel()
    suspend fun await(): TaskState = end.await()

    /** What the user wrote too late for this task. */
    fun nextTaskMessages(): List<RunInbox.UserSteer> = inbox.nextTaskMessages()
}

fun AgentLoop.start(scope: CoroutineScope, spec: RunSpec): RunHandle {
    val handle = RunHandle(spec, events)
    fun interrupted(e: Throwable) {
        handle.end.completeExceptionally(e)
        handle.phases.value = RunPhase.Interrupted
    }
    val job = scope.launch {
        handle.phases.value = RunPhase.Preparing
        val watch = launch { state.collect { handle.phases.value = phaseOf(it) } }
        try {
            val end = run(spec, handle.inbox)
            watch.cancel()
            handle.end.complete(end)
            handle.phases.value = RunPhase.Ended
        } catch (e: Throwable) {
            watch.cancel()
            if (e !is CancellationException || !handle.inbox.wasCancelled) return@launch interrupted(e)
            handle.end.complete(TaskState.Cancelled)
            handle.phases.value = RunPhase.Ended
        }
    }
    // The surroundings may already be gone. Then nothing above ever ran, and nobody may wait for it for ever.
    job.invokeOnCompletion { e -> if (!handle.end.isCompleted) interrupted(e ?: CancellationException("the task never started")) }
    return handle
}

private fun AgentLoop.phaseOf(s: TaskState): RunPhase = when (s) {
    TaskState.Idle -> RunPhase.Preparing
    is TaskState.Running -> RunPhase.Running
    is TaskState.WaitingInput, is TaskState.WaitingConfirmation, is TaskState.WaitingTakeover -> RunPhase.WaitingUser(activeAsk?.askId)
    is TaskState.Held -> RunPhase.Paused(s.reason.code)
    is TaskState.Succeeded, is TaskState.Failed, TaskState.Cancelled -> RunPhase.Finishing
}
