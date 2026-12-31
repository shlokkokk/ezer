package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.safety.guard.GuardCode
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.safety.guard.OffScreenGuard
import com.shlok.ezer.core.safety.guard.Severity
import com.shlok.ezer.core.engine.safety.guard.actionSignature
import com.shlok.ezer.core.tool.fail
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** The time all commands of one task share, and the end of a command that fails the same way again and again. */
internal class CommandLimits(private val budgetMs: Long = BUDGET_MS) : OffScreenGuard {
    private var usedMs = 0L
    private var lastCall: String? = null
    private var failures = 0

    @get:Synchronized override var stop: GuardVerdict? = null
        private set

    @Synchronized override fun exhausted(tool: String): JsonObject? {
        if (tool !in COMMANDS || usedMs < budgetMs) return null
        val refusal = fail(
            "sandbox_budget_exhausted",
            "This task has used its ${budgetMs / 60_000} minutes of command time. Go on without commands, or finish with what is there.",
            recoverable = false,
        ).content
        return JsonObject(refusal + ("usedMs" to JsonPrimitive(usedMs)))
    }

    /** Only a sound time limit is cut. A wrong one stays, so that the normal check can refuse it. */
    @Synchronized override fun capTimeout(call: Part.ToolCall, args: JsonObject): Part.ToolCall {
        if (call.name !in COMMANDS) return call
        val leftSec = ((budgetMs - usedMs) / 1000).coerceAtLeast(1)
        val asked = when (val given = args["timeoutSec"]) {
            null -> DEFAULT_SECONDS
            is JsonPrimitive -> given.takeIf { !it.isString }?.intOrNull?.takeIf { it in 1..MAX_SECONDS } ?: return call
            else -> return call
        }
        if (asked <= leftSec) return call
        return call.copy(argsJson = JsonObject(args + ("timeoutSec" to JsonPrimitive(leftSec))).toString())
    }

    @Synchronized override fun result(tool: String, args: JsonObject, content: JsonObject): List<GuardVerdict> {
        if (tool !in COMMANDS) return emptyList()
        usedMs += (content["durationMs"] as? JsonPrimitive)?.longOrNull?.coerceAtLeast(0) ?: 0
        val call = actionSignature(tool, args)
        if ((content["ok"] as? JsonPrimitive)?.booleanOrNull != false) {
            lastCall = null
            failures = 0
            return emptyList()
        }
        failures = if (call == lastCall) failures + 1 else 1
        lastCall = call
        val severity = when (failures) {
            in 0 until WARN_AT -> return emptyList()
            in WARN_AT until STOP_AT -> Severity.Warn
            else -> Severity.Stop
        }
        val verdict = GuardVerdict(GuardCode.SandboxLoop, severity, buildJsonObject { 
            put("tool", tool)
            put("repeatCount", failures)
            put("hint", "This command keeps failing the same way. Do not send it unchanged again: read its error, then try another way.")
        })
        if (severity == Severity.Stop) stop = verdict
        return listOf(verdict)
    }

    companion object {
        const val BUDGET_MS = 30 * 60_000L
        private val COMMANDS = setOf("run_command", "run_bundled_script")
        private const val DEFAULT_SECONDS = 60
        private const val MAX_SECONDS = 600
        private const val WARN_AT = 3
        private const val STOP_AT = 5
    }
}
