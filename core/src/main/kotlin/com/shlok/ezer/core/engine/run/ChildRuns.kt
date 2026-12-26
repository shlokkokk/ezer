package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.agent.TaskState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
enum class ChildPhase {
    Running,
    Completed,
    Failed,
    Interrupted,
    Unknown,
}

@Serializable
data class ChildRecord(
    val id: String,
    val parentId: String,
    val phase: ChildPhase,
    val result: String? = null,
    val atMs: Long,
    val goal: String = "",
)

data class ChildResult(
    val id: RunId,
    val phase: ChildPhase,
    val text: String,
)

interface ChildRunStore {
    fun save(record: ChildRecord)
    fun get(id: String): ChildRecord?
    fun all(): List<ChildRecord>
}

interface ChildRunHost {
    suspend fun spawn(spec: RunSpec, goal: String): ChildResult
}

interface ChildLoopRunner {
    suspend fun run(spec: RunSpec, inbox: RunInbox): TaskState
    fun cancel()
}

class ChildAgentRunner(
    private val createRunner: (RunSpec, ResourceScope) -> ChildLoopRunner,
    private val store: ChildRunStore? = null,
    private val isOwnerAlive: (RunId) -> Boolean = { true },
    private val clock: () -> Long = System::currentTimeMillis,
) : ChildRunHost {
    private val lock = Any()
    private val active = HashMap<RunId, MutableList<ChildLoopRunner>>()

    override suspend fun spawn(spec: RunSpec, goal: String): ChildResult {
        val parentId = spec.parent ?: RunId("")
        val recordGoal = goal.take(GOAL_LIMIT)
        store?.save(
            ChildRecord(
                id = spec.id.value,
                parentId = parentId.value,
                phase = ChildPhase.Running,
                result = null,
                atMs = clock(),
                goal = recordGoal,
            ),
        )

        val scope = ResourceScope()
        val runner = createRunner(spec, scope)
        val inbox = RunInbox()
        synchronized(lock) {
            active.getOrPut(parentId) { ArrayList() }.add(runner)
        }

        return try {
            val state = runner.run(spec, inbox)
            val (phase, rawText) = when (state) {
                is TaskState.Succeeded -> ChildPhase.Completed to state.answer
                is TaskState.Failed -> ChildPhase.Failed to state.reason
                TaskState.Cancelled -> ChildPhase.Interrupted to "cancelled"
                else -> ChildPhase.Unknown to "unknown"
            }
            val text = rawText.take(MAX_RESULT_CHARS)
            val finalPhase = if (!isOwnerAlive(parentId)) ChildPhase.Unknown else phase
            store?.save(
                ChildRecord(
                    id = spec.id.value,
                    parentId = parentId.value,
                    phase = finalPhase,
                    result = text,
                    atMs = clock(),
                    goal = recordGoal,
                ),
            )
            ChildResult(spec.id, finalPhase, text)
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                store?.save(
                    ChildRecord(
                        id = spec.id.value,
                        parentId = parentId.value,
                        phase = ChildPhase.Interrupted,
                        result = "interrupted",
                        atMs = clock(),
                        goal = recordGoal,
                    ),
                )
            }
            throw e
        } catch (t: Throwable) {
            val text = (t.message ?: t::class.simpleName ?: "error").take(MAX_RESULT_CHARS)
            store?.save(
                ChildRecord(
                    id = spec.id.value,
                    parentId = parentId.value,
                    phase = ChildPhase.Failed,
                    result = text,
                    atMs = clock(),
                    goal = recordGoal,
                ),
            )
            ChildResult(spec.id, ChildPhase.Failed, text)
        } finally {
            synchronized(lock) {
                val list = active[parentId]
                list?.remove(runner)
                if (list != null && list.isEmpty()) {
                    active.remove(parentId)
                }
            }
            withContext(NonCancellable) {
                scope.close()
            }
        }
    }

    fun cancelAll(parentId: RunId) {
        val toCancel = synchronized(lock) {
            active.remove(parentId)?.toList().orEmpty()
        }
        for (runner in toCancel) {
            runner.cancel()
        }
    }

    companion object {
        const val MAX_RESULT_CHARS: Int = 4000
        private const val GOAL_LIMIT: Int = 200
    }
}
