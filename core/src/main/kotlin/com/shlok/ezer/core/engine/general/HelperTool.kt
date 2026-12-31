package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.ArgProblem
import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.ChildPhase
import com.shlok.ezer.core.run.ChildRunHost
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Trust
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Hands a bounded question to one helper task, or several to as many at once. A helper gets what the task itself may use, never more. */
internal class HelperTool(private val task: RunSpec, private val host: ChildRunHost, private val newId: () -> String) :
    GeneralTool("spawn_agent", Verb.SpawnAgent, Risk.Write, Leaves.Task, null, offScreen = true) {
    /** A helper has limits of its own, and takes longer than any single step. */
    override val boundsItself get() = true
    override val sheet = sheet(
        "goal" to textField("One bounded research question, for a single child agent. Use tasks instead to run several at once."),
        "tasks" to textsField("Run several child agents at the same time, one goal per item. They all run in parallel and this call returns when every one is done; " +
            "use it whenever the answers do not depend on each other. Up to $MOST_TASKS items.", max = MOST_TASKS),
        "format" to textField("Optional output format.", FORMATS),
        "maxSteps" to wholeField("Optional step budget for the child, 1-40 (default 15); larger values are lowered to 40.", 1),
        "maxResultChars" to wholeField("Optional length limit of the returned result in characters, 500-8000 (default 4000); values outside are moved into range.", 1),
        about = Prompts.tool("spawn_agent", "steps" to STEPS, "chars" to CHARS, "maxSteps" to MOST_STEPS, "maxChars" to MOST_CHARS),
    )

    private class Done(val goal: String, val id: String?, val phase: ChildPhase, val text: String, val full: Int, val broke: Boolean = false) {
        val ok get() = phase == ChildPhase.Completed
    }

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val goals = args.texts("tasks", 1..MOST_TASKS, MOST_GOAL)
            ?: listOf(args.text("goal", max = MOST_GOAL)?.trim() ?: throw ArgProblem("goal", "required, or give tasks to run several at once"))
        val format = args.choice("format", FORMATS)
        val steps = (args.whole("maxSteps", Int.MIN_VALUE, Int.MAX_VALUE) ?: STEPS).coerceIn(1, MOST_STEPS)
        val most = (args.whole("maxResultChars", Int.MIN_VALUE, Int.MAX_VALUE) ?: CHARS).coerceIn(500, MOST_CHARS)
        val alone = goals.size == 1
        val done = coroutineScope { goals.map { goal -> async { help(goal, format, steps, most, alone) } }.awaitAll() }
        return ToolExecution(if (alone) one(done.single(), steps, withText = true) else buildJsonObject {
            put("ok", done.all { it.ok })
            put("ranInParallel", done.size)
            put("result", Untrusted.wrap(done.joinToString("\n\n") { "### ${it.goal}\n${it.text}" }))
            put("results", JsonArray(done.map { one(it, steps, withText = false) }))
        }).observing(*done.map { Observation(ObsKind.Reply, it.text, source = "child", trust = Trust.Untrusted) }.toTypedArray())
    }

    private fun one(d: Done, steps: Int, withText: Boolean): JsonObject = buildJsonObject {
        put("ok", d.ok)
        put("goal", d.goal)
        d.id?.let { put("childRunId", it) }
        put("status", d.phase.name.lowercase())
        put("maxSteps", steps)
        if (d.broke) put("error", Untrusted.wrap(d.text))
        if (withText) put("result", Untrusted.wrap(d.text))
        cut(d)
    }

    private fun JsonObjectBuilder.cut(d: Done) { if (d.full > d.text.length) { put("truncated", true); put("fullLength", d.full) } }

    /** One that breaks down costs only its own answer. */
    private suspend fun help(goal: String, format: String?, steps: Int, most: Int, alone: Boolean): Done = try {
        val r = host.spawn(spec(goal, steps, alone), format)
        Done(goal, r.id.value, r.phase, r.text.takeWhole(most), r.text.length)
    } catch (e: CancellationException) { throw e } catch (e: Exception) {
        val why = Redactor.text("Subtask failed to start: ${e.message ?: e::class.simpleName}")
        Done(goal, null, ChildPhase.Failed, why.takeWhole(most), why.length, broke = true)
    }

    /** Several at once would fight for the one phone. */
    private fun spec(goal: String, steps: Int, alone: Boolean) = RunSpec(
        id = RunId(newId()), goal = goal, threadId = task.threadId,
        provenance = RunProvenance(RunOrigin.Child, Attendance.Unattended, task.provenance.groupChat, ownerParent = task.provenance.ownerTask),
        capabilities = PARTS.filter { (task.capabilities == null || it in task.capabilities) && (alone || it != "phone") }.toSet(),
        readOnly = task.readOnly, parent = task.id, stepBudget = steps, parallelChild = !alone, guest = task.guest,
        miniappScope = task.miniappScope,
    )

    private companion object {
        const val MOST_TASKS = 20
        const val STEPS = 15
        const val MOST_STEPS = 40
        const val CHARS = 4000
        const val MOST_CHARS = 8000
        const val MOST_GOAL = 4000
        val FORMATS = listOf("text", "json")
        val PARTS = listOf("phone", "web", "sandbox", "miniapp")
    }
}
