package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.run.ChildPhase
import com.shlok.ezer.core.run.ChildRecord
import com.shlok.ezer.core.run.ChildResult
import com.shlok.ezer.core.run.ChildRunHost
import com.shlok.ezer.core.run.ChildRunStore
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunSpec
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Runs helper tasks for a task. [ownerAlive]: whether the task that asked is still there to use what comes of it. */
class ChildAgentRunner(
    private val create: (RunSpec, ResourceScope) -> AgentLoop,
    private val store: ChildRunStore,
    private val ownerAlive: (RunId) -> Boolean = { true },
    private val clock: () -> Long = System::currentTimeMillis,
) : ChildRunHost {
    constructor(create: (RunSpec) -> AgentLoop, store: ChildRunStore, ownerAlive: (RunId) -> Boolean = { true }, clock: () -> Long = System::currentTimeMillis) :
        this({ spec, _ -> create(spec) }, store, ownerAlive, clock)

    private val running = HashMap<RunId, MutableSet<AgentLoop>>()

    override suspend fun spawn(spec: RunSpec, format: String?): ChildResult {
        val parent = requireNotNull(spec.parent) { "a helper task needs the task it helps" }
        require(spec.provenance.origin == RunOrigin.Child) { "a helper task has the rights of one" }
        fun save(phase: ChildPhase, result: String? = null) =
            store.save(ChildRecord(spec.id.value, parent.value, phase, result?.takeWhole(MAX_RESULT_CHARS), clock(), spec.goal.takeWhole(GOAL_CHARS)))

        val resources = ResourceScope()
        try {
            val loop = create(spec, resources)
            synchronized(running) { running.getOrPut(parent, ::mutableSetOf) += loop }
            try {
                save(ChildPhase.Running)
                val (ended, said) = result(loop.run(spec, RunInbox()))
                val text = if (format == "json" && !isJson(said)) "$said\n(the child run's JSON did not pass validation; the original text is kept)" else said
                // What it found is kept first, whoever still waits for it.
                save(ended, text)
                if (ownerAlive(parent)) return ChildResult(spec.id, ended, text)
                save(ChildPhase.Unknown, text)
                return ChildResult(spec.id, ChildPhase.Unknown, text)
            } catch (e: CancellationException) {
                save(ChildPhase.Interrupted, INTERRUPTED)
                throw e
            } catch (e: Exception) {
                // Otherwise it would be there as running for ever.
                save(ChildPhase.Failed, e.message ?: e::class.simpleName)
                throw e
            } finally {
                synchronized(running) { running[parent]?.let { it -= loop; if (it.isEmpty()) running -= parent } }
            }
        } finally {
            resources.close()
        }
    }

    private fun result(end: TaskState): Pair<ChildPhase, String> = when (end) {
        is TaskState.Succeeded -> ChildPhase.Completed to end.answer
        is TaskState.Failed -> ChildPhase.Failed to end.reason
        TaskState.Cancelled -> ChildPhase.Interrupted to INTERRUPTED
        else -> ChildPhase.Completed to "no result"
    }

    private fun isJson(text: String) = try { Json.parseToJsonElement(text); true } catch (_: SerializationException) { false }

    fun cancelAll(parent: RunId) { synchronized(running) { running[parent].orEmpty().toList() }.forEach(AgentLoop::cancel) }

    companion object {
        const val MAX_RESULT_CHARS = 4_000
        private const val GOAL_CHARS = 200
        private const val INTERRUPTED = "interrupted"
    }
}
