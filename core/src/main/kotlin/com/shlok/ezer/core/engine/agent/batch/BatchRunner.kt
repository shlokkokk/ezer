package com.shlok.ezer.core.engine.agent.batch

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.engine.action.ActionExecutor
import com.shlok.ezer.core.engine.action.ActionOutcome
import com.shlok.ezer.core.engine.action.Happened
import com.shlok.ezer.core.engine.action.Origin
import com.shlok.ezer.core.engine.action.Refusals
import com.shlok.ezer.core.engine.run.SKIPPED_FOR_NEW_MESSAGE
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.UntilOutcome
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Does several steps for one call of the model. As soon as one of them does not go as expected, the rest is left and the model looks again. */
class BatchRunner(
    private val tools: ToolDispatcher,
    private val guards: OperationGuards,
    private val executor: ActionExecutor,
    /** Hears of every step what the guards had against it, and may give advice. */
    private val noteVerdicts: (step: BatchStep, exec: ToolExecution?, verdicts: List<GuardVerdict>) -> String? = { _, _, _ -> null },
    private val steerWaiting: () -> Boolean = { false },
) {
    /** Where it ended early. [executed]: whether that step itself was still made. [entries]: how it and what comes after it are told. */
    private class Stop(val index: Int, val reason: String, val executed: Boolean, val entries: List<JsonObject>, val refused: ActionOutcome.Refused? = null)

    val verdicts = mutableListOf<GuardVerdict>()

    /** How long steps waited for something, which does not count as their own time. */
    var waitedMs = 0L
        private set
    private var advice: String? = null

    suspend fun run(steps: List<BatchStep>, callId: String, step: Int = 0): ToolExecution {
        val done = mutableListOf<JsonObject>()
        val seen = mutableListOf<Observation>()
        var last: ToolExecution? = null
        var stop: Stop? = null
        for ((i, s) in steps.withIndex()) {
            if (i > 0) {
                if (steerWaiting()) { stop = leaveFrom(steps, i); break }
                tools.settle(SETTLE_MS)
            }
            val outcome = executor.run(Part.ToolCall("$callId.${i + 1}", s.tool, s.argsJson), Origin.Batch(step))
            val before = outcome.before
            note(s, null, before)
            if (outcome !is ActionOutcome.Ran) {
                val refused = outcome as? ActionOutcome.Refused
                val why = refused?.content?.get("message")?.takeIf { AppAccessDenied.isAppAccessCode(refused.code) }
                stop = notRun(i, s.tool, refused?.code ?: "cancelled", refused, why, before, refused?.happened ?: Happened.No)
                break
            }
            val exec = outcome.exec
            waitedMs += exec.waitMs
            if (exec.content["error"] == JsonPrimitive(NEW_MESSAGE)) { stop = leaveFrom(steps, i); break }
            seen += exec.observations
            last = exec
            note(s, exec, outcome.after)

            val isLast = i == steps.lastIndex
            val after = check(s, exec, isLast)
            val told = entry(s.tool) { tell(s, exec, after, before + outcome.after) }
            val reason = after.failed ?: NEW_MESSAGE.takeIf { isLast && after.wait?.stopped == UntilOutcome.NEW_MESSAGE }
            if (reason != null) { stop = Stop(i, reason, executed = true, listOf(JsonObject(told + ("executed" to JsonPrimitive(true))))); break }
            done += told
            if (guards.stop != null && !isLast) { stop = notRun(i + 1, steps[i + 1].tool, "guard_stopped"); break }
        }
        executor.recorder.run { event(RunEvent.Batch(now(), stop?.index ?: steps.size, steps.size, stop != null, stop?.reason)) }
        val keepsScreens = executor.recorder.savesScreens
        return ToolExecution(
            result(steps.size, done, stop, last), changed = last?.changed, frame = if (keepsScreens) null else last?.frame ?: last?.image, screenElements = last?.screenElements,
            images = last?.images.orEmpty(), imageIds = last?.imageIds.orEmpty(), place = last?.place, observations = seen,
        )
    }

    private fun note(s: BatchStep, exec: ToolExecution?, found: List<GuardVerdict>) {
        verdicts += found
        noteVerdicts(s, exec, found)?.let { advice = it }
    }

    private fun leaveFrom(steps: List<BatchStep>, i: Int) = Stop(i, NEW_MESSAGE, executed = false, steps.drop(i).map { failed(it.tool, NEW_MESSAGE) })

    /** [happened]: a step can turn out to be off limits only after it was made. */
    private fun notRun(
        i: Int, tool: String, reason: String, refused: ActionOutcome.Refused? = null, message: JsonElement? = null, found: List<GuardVerdict> = emptyList(),
        happened: Happened = Happened.No,
    ) = Stop(i, reason, executed = happened == Happened.Yes, listOf(JsonObject(failed(tool, reason, happened) + listOfNotNull(
        message?.let { "message" to it }, found.takeIf { it.isNotEmpty() }?.let { "guard" to JsonArray(it.map(GuardVerdict::toJson)) },
    ))), refused)

    private fun failed(tool: String, reason: String, happened: Happened = Happened.No) = entry(tool) {
        put("ok", false)
        put("error", reason)
        if (happened == Happened.Maybe) put(Refusals.MAYBE, true) else put("executed", happened == Happened.Yes)
    }

    private fun entry(tool: String, more: JsonObjectBuilder.() -> Unit) = buildJsonObject { put("tool", tool); more() }

    /** [failed]: why the steps after this one cannot simply go on. */
    private class Checked(val failed: String?, val wait: UntilOutcome?)

    private suspend fun check(s: BatchStep, exec: ToolExecution, isLast: Boolean): Checked {
        val c = exec.content
        val wrong = when {
            c["ok"] != JsonPrimitive(true) -> c.text("error") ?: "failed"
            c["verification"] == JsonPrimitive("mismatch") -> "action_not_applied"
            "app_switched" in c -> "app_switched"
            "opened" in c -> "opened_elsewhere"
            "limitReached" in c -> "limit_reached"
            else -> null
        }
        if (wrong != null) return Checked(wrong, null)
        // Something is on the screen that has to be looked at, unless the model said what should be there next.
        val unclear = !isLast && (c["screen"] as? JsonObject)?.let(::isUnclear) == true
        val wait = s.until?.takeIf { !unclear || it.appears != null }?.let { tools.waitUntil(it, executor.recorder::now, steerWaiting) }
        waitedMs += wait?.waitedMs ?: 0
        return Checked(when {
            wait == null -> "screen_needs_review".takeIf { unclear }
            wait.met || wait.stopped == UntilOutcome.NEW_MESSAGE -> null
            else -> if (wait.stopped == UntilOutcome.TIMEOUT) "expectation_unmet" else wait.stopped
        }, wait)
    }

    private fun isUnclear(screen: JsonObject) = listOf("imageReason", "captureError", "note").any { it in screen } ||
        screen["protected"] == JsonPrimitive(true) || screen["readable"] == JsonPrimitive(false)

    private fun JsonObjectBuilder.tell(s: BatchStep, exec: ToolExecution, after: Checked, found: List<GuardVerdict>) {
        val c = exec.content
        put("ok", after.failed == null)
        exec.changed?.let { put("changed", it) }
        (c["effect"] as? JsonObject)?.text("kind")?.let { put("effect", it) }
        copy(c, "verification")
        after.failed?.let { put("error", it) }
        after.wait?.let { w ->
            if (!w.met) s.until?.let { BatchSteps.fields(it).forEach { (k, v) -> put(k, v) } }
            put("wait", buildJsonObject { put("met", w.met); w.stopped?.let { put("stopped", it) }; put("waited_ms", w.waitedMs) })
        }
        copy(c, "app_switched")
        if (copy(c, "opened")) copy(c, "hint")
        copy(c, "chooser")
        if (copy(c, "limitReached")) copy(c, "hint")
        if (found.isNotEmpty()) put("guard", JsonArray(found.map(GuardVerdict::toJson)))
    }

    private fun JsonObjectBuilder.copy(from: JsonObject, name: String): Boolean = from[name]?.also { put(name, it) } != null

    private fun result(total: Int, done: List<JsonObject>, stop: Stop?, last: ToolExecution?): JsonObject = buildJsonObject {
        put("ok", stop == null)
        if (stop != null) tellStop(stop, "Step ${stop.index + 1} of $total", total)
        advice?.let { put("advice", it) }
        put("completed", stop?.index ?: total)
        put("total", total)
        put("steps", JsonArray(done + stop?.entries.orEmpty()))
        last?.content?.get("screen")?.let { put("screen", it) }
        if (stop != null) put("recoverable", true)
    }

    private fun JsonObjectBuilder.tellStop(stop: Stop, which: String, total: Int) {
        val hit = stop.refused?.hit
        if (stop.reason == "confirmation_required") {
            put("error", stop.reason)
            if (hit != null) { put("action", hit.action.name); put("matched", hit.matched) }
            val ask = stop.refused?.content?.get(Refusals.ASK_FIRST)?.also { put(Refusals.ASK_FIRST, it) }
            put("message", if (ask != null) Feedback.format("ask_first.in_steps", "step" to "${stop.index + 1}", "of" to "$total", "what" to hit?.matched.orEmpty())
                else "$which spends money (${hit?.matched}). It was not run, and the steps after it were not run either. Payment steps never go in do_steps: " +
                    if (executor.confirms) "follow the step's message (request_confirmation, or hand_to_user for a payment), then do that step on its own as a single tool call."
                    else "do it on its own as a single tool call, not as part of a batch.")
            put("counts_as_failure", false)
            return
        }
        put("error", "batch_stopped")
        put("reason", stop.reason)
        when {
            stop.reason == NEW_MESSAGE -> {
                val what = if (stop.executed) "$which was run, but waiting for its condition was cut short" else "Steps ${stop.index + 1}-$total of $total were skipped"
                put("message", "$what to handle a new message from the user. Read the message first, then decide what to do next.")
                put("counts_as_failure", false)
            }
            AppAccessDenied.isAppAccessCode(stop.reason) -> {
                put("message", (stop.entries.first().text("message") ?: "$which was not run (${stop.reason}).") + " The remaining steps in this batch were not run.")
                put("retryable", false)
            }
            else -> put("message", (if (stop.executed) "$which was run but did not pass its check (${stop.reason})" else "$which was not run (${stop.reason})") +
                "; the steps after it were not run. Check the screen, then continue one step at a time or with a new batch.")
        }
    }

    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

    companion object {
        const val NEW_MESSAGE = SKIPPED_FOR_NEW_MESSAGE
        private const val SETTLE_MS = 1_500L

        fun parse(argsJson: String, available: Set<String>, batchable: List<String>): Pair<List<BatchStep>?, String?> = BatchSteps.parse(argsJson, available, batchable)
        fun redactArgs(argsJson: String): String = BatchSteps.redactArgs(argsJson)
        fun spec(batchable: List<String>): ToolSpec = BatchSteps.spec(batchable)

        /** Null when all steps are on the same screen or page. */
        fun mixedSurface(steps: List<BatchStep>, surfaceOf: (String) -> String?): String? =
            steps.mapNotNull { surfaceOf(it.tool) }.distinct().takeIf { it.size > 1 }?.let { Feedback.format("batch.mixed_surface", "surfaces" to it.joinToString(", ")) }
    }
}
