package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.engine.run.record.RunEvent
import com.shlok.ezer.core.engine.safety.guard.GuardVerdict
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Integrates [BatchRunner] (`do_steps`) execution with loop history, events, and [ScreenElementTable].
 */
object AgentLoopBatch {
    suspend fun run(
        step: Int,
        callId: String,
        argsJson: String,
        flags: SpeedFlags,
        eachLoop: EachLoopDetector,
        steerWaiting: () -> Boolean,
        guardStop: () -> GuardVerdict?,
        executeStep: suspend (index: Int, batchStep: BatchStep) -> BatchStepResult,
        emit: (RunEvent) -> Unit,
        clock: () -> Long = System::currentTimeMillis,
    ): Pair<String, TaskState.Failed?> {
        eachLoop.reset()
        val parsed = BatchRunner.parse(argsJson)
        if (parsed.isFailure) {
            val err = buildJsonObject {
                put("ok", false)
                put("error", "invalid_arguments")
                put("message", parsed.exceptionOrNull()?.message ?: "invalid do_steps arguments")
            }.toString()
            return err to null
        }
        val steps = parsed.getOrThrow()
        val outcome = BatchRunner.run(
            steps = steps,
            steerWaiting = steerWaiting,
            guardStopped = { guardStop() != null },
            execute = executeStep,
        )
        emit(RunEvent.Batch(clock(), step, steps.size, outcome.stopped, outcome.reason))

        val payload = buildJsonObject {
            put("ok", !outcome.stopped)
            put("ran", outcome.results.size)
            put("total", steps.size)
            outcome.reason?.let { put("stopped_reason", it) }
            put("results", buildJsonArray {
                for (r in outcome.results) {
                    val content = if (flags.tablesAtBirth && r.ok) {
                        ScreenElementTable.text(r.content)
                    } else {
                        r.content
                    }
                    add(buildJsonObject {
                        put("index", r.index)
                        put("tool", r.tool)
                        put("ok", r.ok)
                        put("result", content)
                    })
                }
            })
        }.toString()

        emit(
            RunEvent.ToolResult(
                atMs = clock(),
                step = step,
                tool = BatchRunner.DO_STEPS_TOOL,
                resultJson = payload,
                changed = !outcome.stopped && outcome.results.isNotEmpty(),
                screenshotId = null,
                source = "batch",
                callId = callId,
            ),
        )
        val stop = guardStop()?.let(StopRules::guard)
        return payload to stop
    }
}
