package com.shlok.ezer.core.engine.agent.progress

import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonPrimitive

/** Keeps the [plan] of a running task, and reminds the model of what is still open. */
internal class TaskProgressTracker(private val now: () -> Long, private val emit: (RunEvent) -> Unit) {
    var plan = CompletionPlan()
        private set
    private var changedAt = 0

    fun state(step: Int) = plan.state(stale = step - changedAt >= REMIND_EVERY)

    fun pending(step: Int, afterFirstTool: Boolean = false): String? {
        if (plan.complete) return null
        if (afterFirstTool && plan.criteria.isEmpty()) {
            emit(RunEvent.State(now(), "task_progress_plan_reminder", step.toString()))
            return "No goal checklist: <task_progress>"
        }
        if (plan.criteria.size < 2) return null
        val quiet = step - changedAt
        val remind = quiet > 0 && quiet % REMIND_EVERY == 0
        return "Pending goal IDs: ${plan.open.joinToString("; ") { (id, goal) -> "$id: ${JsonPrimitive(goal)}" }}." +
            if (remind) " If any is now verified, report its ID and evidence with this reply." else ""
    }

    /** Takes the report out of [raw] and gives what is left. */
    fun accept(raw: String, step: Int): String = CompletionPlanBlock.extract(raw).also { acceptParsed(it, step) }.text

    /** False when something in it was wrong. What was right counts all the same. */
    fun acceptParsed(parsed: CompletionPlanBlock.Extracted, step: Int): Boolean {
        val wrong = parsed.errors.toMutableList()
        for (update in parsed.updates) {
            val before = plan
            try { plan = before.apply(update) } catch (e: IllegalArgumentException) { wrong += e.message ?: "invalid progress" }
            if (plan == before) continue
            if (plan.confirmedIds != before.confirmedIds || plan.criteria != before.criteria) changedAt = step
            emit(plan.event(now()))
        }
        wrong.forEach { emit(RunEvent.State(now(), "task_progress_invalid", RunEvent.clip(it))) }
        return wrong.isEmpty()
    }

    private companion object { const val REMIND_EVERY = 3 }
}

/** Notices when a task that gathers things only finds what it already had. */
internal class NewDataTracker {
    private val seen = HashSet<Long>()
    var stale = 0
        private set

    /** True when this was the last time in a row that is put up with. */
    fun after(verb: Verb?, exec: ToolExecution): Boolean {
        if (exec.content["ok"] != JsonPrimitive(true)) return false
        val read = exec.observations.filter { it.kind != ObsKind.Fact && it.text.isNotBlank() }
        if (read.isEmpty()) return false
        val new = read.count { seen.add(mark(listOf(it.kind.wire, it.place?.kind?.wire.orEmpty(), it.place?.name.orEmpty(), it.text).joinToString("\u0000"))) } > 0
        when {
            new -> stale = 0
            verb in GATHERS -> stale++
            else -> return false
        }
        return stale >= LIMIT
    }

    /** A task may read a lot, so only a number of each text is kept. */
    private fun mark(text: String): Long = text.toByteArray().fold(-0x340d631b7bdddcdbL) { h, b -> (h xor (b.toLong() and 0xff)) * 0x100000001b3L }

    companion object {
        const val LIMIT = 5
        private val GATHERS = setOf(
            Verb.Observe, Verb.ListElements, Verb.PhoneExtract, Verb.ReadPage, Verb.Query, Verb.Collect, Verb.EvaluateJs, Verb.SiteCommand,
        )
    }
}
