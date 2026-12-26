package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.tool.Until
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

data class BatchStep(
    val tool: String,
    val argsJson: String,
    val until: Until? = null,
)

data class BatchStepResult(
    val index: Int,
    val tool: String,
    val ok: Boolean,
    val content: String,
    val requiresConfirmation: Boolean = false,
)

data class BatchOutcome(
    val results: List<BatchStepResult>,
    val stopped: Boolean,
    val reason: String? = null,
)

object BatchRunner {
    const val DO_STEPS_TOOL = "do_steps"
    const val MIN_STEPS = 1
    const val MAX_STEPS = 20
    const val EXPECT_MAX = 200
    const val SETTLE_MS = 1_500L
    const val NEW_MESSAGE = "new_message"
    const val GUARD_STOPPED = "guard_stopped"
    const val CONFIRMATION_REQUIRED = "confirmation_required"
    const val BATCH_STOPPED = "batch_stopped"

    val STEP_FIELDS: Set<String> = setOf(
        "tool",
        "args",
        "expect",
        "expect_gone",
        "expect_app",
        "wait_stable",
        "timeout_s",
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(argsJson: String): Result<List<BatchStep>> {
        val root = try {
            json.parseToJsonElement(argsJson) as? JsonObject
        } catch (e: Exception) {
            return Result.failure(IllegalArgumentException("Invalid JSON for do_steps: ${e.message}"))
        } ?: return Result.failure(IllegalArgumentException("do_steps arguments must be a JSON object"))

        val arr = root["steps"] as? JsonArray
            ?: return Result.failure(IllegalArgumentException("do_steps requires a `steps` array"))
        if (arr.size !in MIN_STEPS..MAX_STEPS) {
            return Result.failure(IllegalArgumentException("do_steps requires $MIN_STEPS..$MAX_STEPS steps (got ${arr.size})"))
        }

        val steps = mutableListOf<BatchStep>()
        for ((i, el) in arr.withIndex()) {
            val obj = el as? JsonObject
                ?: return Result.failure(IllegalArgumentException("step[$i] must be an object"))
            val extra = obj.keys - STEP_FIELDS
            if (extra.isNotEmpty()) {
                return Result.failure(IllegalArgumentException("step[$i] has unknown field(s): ${extra.joinToString()}"))
            }
            val tool = obj["tool"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: return Result.failure(IllegalArgumentException("step[$i] is missing `tool`"))
            val args = (obj["args"] as? JsonObject)?.toString() ?: "{}"
            val expect = obj["expect"]?.jsonPrimitive?.contentOrNull?.take(EXPECT_MAX)
            val expectGone = obj["expect_gone"]?.jsonPrimitive?.contentOrNull?.take(EXPECT_MAX)
            val expectApp = obj["expect_app"]?.jsonPrimitive?.contentOrNull?.take(EXPECT_MAX)
            val stable = obj["wait_stable"]?.jsonPrimitive?.booleanOrNull ?: false
            val timeoutMs = obj["timeout_s"]?.jsonPrimitive?.intOrNull?.let { (it * 1_000L).coerceIn(1_000L, Until.MAX_MS) }
                ?: Until.DEFAULT_MS
            val until = if (expect != null || expectGone != null || expectApp != null || stable) {
                Until(appears = expect, gone = expectGone, place = expectApp, stable = stable, timeoutMs = timeoutMs)
            } else {
                null
            }
            steps += BatchStep(tool, args, until)
        }
        return Result.success(steps)
    }

    suspend fun run(
        steps: List<BatchStep>,
        steerWaiting: () -> Boolean,
        guardStopped: () -> Boolean = { false },
        execute: suspend (index: Int, step: BatchStep) -> BatchStepResult,
        settle: suspend (Long) -> Unit = { delay(it) },
    ): BatchOutcome {
        val results = mutableListOf<BatchStepResult>()
        for ((i, step) in steps.withIndex()) {
            if (steerWaiting()) {
                return BatchOutcome(results, stopped = true, reason = NEW_MESSAGE)
            }
            if (guardStopped()) {
                return BatchOutcome(results, stopped = true, reason = GUARD_STOPPED)
            }
            val res = execute(i, step)
            results += res
            if (res.requiresConfirmation) {
                return BatchOutcome(results, stopped = true, reason = CONFIRMATION_REQUIRED)
            }
            if (!res.ok) {
                return BatchOutcome(results, stopped = true, reason = BATCH_STOPPED)
            }
            if (i < steps.lastIndex) {
                if (steerWaiting()) {
                    return BatchOutcome(results, stopped = true, reason = NEW_MESSAGE)
                }
                settle(SETTLE_MS)
            }
        }
        return BatchOutcome(results, stopped = false, reason = null)
    }
}
