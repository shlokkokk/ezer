package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.safety.guard.GuardVerdict
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** How a batch tells about a step it stopped at. Whether the step was made comes from the outcome and is never guessed from the code. */
object BatchWords {
    private val PASSED_ON = listOf("message", "action", "matched", "ask_first", "package")

    fun stoppedAt(tool: String, outcome: StepOutcome): JsonObject = buildJsonObject {
        put("tool", tool)
        put("ok", false)
        val content = when (outcome) {
            is StepOutcome.Refused -> outcome.content
            is StepOutcome.Ran -> outcome.content
            is StepOutcome.Cancelled -> StepWords.cancelled(outcome.happened)
        }
        content["error"]?.let { put("error", it) }
        when (outcome.happened) {
            Happened.No -> put(StepWords.EXECUTED, false)
            Happened.Yes -> put(StepWords.EXECUTED, true)
            Happened.Maybe -> put(StepWords.MAY_HAVE_HAPPENED, true)
        }
        PASSED_ON.forEach { k -> content[k]?.let { put(k, it) } }
        verdicts(outcome).takeIf { it.isNotEmpty() }?.let { v -> put("guard", JsonArray(v.map(GuardVerdict::toJson))) }
    }

    /** One sentence for the end of the batch. */
    fun line(number: Int, tool: String, outcome: StepOutcome): String {
        val code = ((outcome as? StepOutcome.Refused)?.code ?: "stopped")
        return "Step $number ($tool) " + when (outcome.happened) {
            Happened.No -> "was not run ($code)."
            Happened.Yes -> "was run, then the batch stopped there ($code). Do not repeat it."
            Happened.Maybe -> "was started and may have happened ($code). Do not repeat it; look first."
        }
    }

    private fun verdicts(o: StepOutcome) = if (o is StepOutcome.Ran) o.verdicts else o.before
}
