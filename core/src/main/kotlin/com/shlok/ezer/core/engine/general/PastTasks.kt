package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.failed
import com.shlok.ezer.core.engine.memory.TaskMemory
import com.shlok.ezer.core.engine.memory.TaskMemoryIndex
import com.shlok.ezer.core.engine.memory.TaskMemoryStore
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

private fun JsonObjectBuilder.about(task: TaskMemory) {
    put("id", task.id); put("goal", task.goal); put("conclusion", task.conclusion)
    put("apps", JsonArray(task.apps.map(::JsonPrimitive))); put("sites", JsonArray(task.sites.map(::JsonPrimitive)))
    put("at", minute(task.createdAt))
}

private fun TaskMemoryStore.ready() = available || reloadIfNeeded()

private fun missing() = failed("not_found", Feedback["task_memory.not_found"])
private val ID = textField("Exact id returned by task_memory_search. Never guess an id.")

internal class PastTaskSearch(private val tasks: TaskMemoryStore) : GeneralTool("task_memory_search", Verb.TaskMemorySearch, Risk.Read, Leaves.Nothing, null) {
    override val sheet = sheet(
        "query" to textField("Words to look for in the task title, its one-line conclusion or its steps, 1-100 characters."),
        "app" to textField("Optional package name to filter by (only tasks that touched this app)."),
        "since" to textField("Optional lower bound on when the task ran, as yyyy-MM-dd."),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val query = args.text("query", max = 100)?.trim().orEmpty()
        val app = args.text("app")?.trim()
        val since = args.text("since")?.trim()?.let { day ->
            try { LocalDate.parse(day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
            catch (_: DateTimeParseException) { return failed("since_invalid", Feedback["task_memory.since_invalid"]) }
        }
        tasks.ready()
        val found = TaskMemoryIndex(tasks.items.value).search(query, app, since, MOST)
        return answer {
            putJsonArray("tasks") { found.forEach { addJsonObject { about(it); put("steps", it.steps.size) } } }
            if (found.isEmpty()) put("message", Feedback["task_memory.none"])
        }
    }

    private companion object { const val MOST = 10 }
}

internal class PastTaskTimeline(private val tasks: TaskMemoryStore) : GeneralTool("task_memory_timeline", Verb.TaskMemoryTimeline, Risk.Read, Leaves.Nothing, null) {
    override val sheet = sheet("id" to ID, required = listOf("id"))

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val id = args.text("id")!!
        tasks.ready()
        val task = tasks.items.value.firstOrNull { it.id == id } ?: return missing()
        return answer {
            about(task)
            putJsonArray("steps") { task.steps.forEachIndexed { i, step -> addJsonObject { put("n", i + 1); put("at", minute(step.atMs)); put("label", step.label) } } }
        }
    }
}

internal class PastTaskStep(private val tasks: TaskMemoryStore) : GeneralTool("task_memory_step", Verb.TaskMemoryStep, Risk.Read, Leaves.Nothing, null) {
    override val sheet = sheet("id" to ID, "step" to wholeField("Which step to read, from task_memory_timeline (1 = first).", 1), required = listOf("id", "step"))

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val id = args.text("id")!!
        tasks.ready()
        val task = tasks.items.value.firstOrNull { it.id == id } ?: return missing()
        val number = args.whole("step", 1, Int.MAX_VALUE)!!
        val step = task.steps.getOrNull(number - 1) ?: return failed("step_not_found", Feedback.format("task_memory.step_not_found", "steps" to task.steps.size))
        return answer {
            put("id", task.id); put("goal", task.goal); put("step", number); put("at", minute(step.atMs)); put("label", step.label); put("detail", step.detail)
        }.observing(if (step.detail.isBlank()) null else Observation(ObsKind.Read, step.detail, source = "task_memory"))
    }
}
