package com.shlok.ezer.core.engine.agent.progress

import com.shlok.ezer.core.agent.ProgressCount
import com.shlok.ezer.core.engine.knowledge.KnowledgeEntry
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.screen.observation.PlaceKind
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The part of a task that is being worked on. It says nothing about what is proven to be done. */
data class TaskStage(val number: Int, val total: Int, val label: String, val detail: String) {
    val ordinal: String get() = "$number/$total"

    /** For the small display: with its label only where that fits. */
    val compact: String get() = "$ordinal $label".takeIf { label.isNotBlank() && it.length <= COMPACT_CHARS } ?: ordinal

    /** What is behind this stage is done, the stage itself is not. */
    val count: ProgressCount get() = ProgressCount((number - 1).coerceIn(0, total), total)

    private companion object { const val COMPACT_CHARS = 14 }
}

/** Follows a task through its parts. The parts come from the apps that the user named, or else a model is asked once for them. */
class TaskStages(private val changed: () -> Unit = {}) {
    @Volatile var current: TaskStage? = null
        private set
    private var plan = emptyList<Stage>()
    private var apps = StageApps.of(emptyList(), emptyList())

    /** The user named the apps in order: what the task opens then tells how far it is. */
    private var byApps = false
    private var asked = false

    internal fun prepare(words: String, installed: List<Pair<String, String>>, knowledge: List<KnowledgeEntry>) {
        apps = StageApps.of(installed, knowledge)
        plan = apps.inOrder(words)
        byApps = plan.isNotEmpty()
        asked = false
        if (byApps || current != null) moveTo(1)
    }

    /** At most one short question to [model] for a task, and none when the order is known. */
    internal suspend fun planIfNeeded(words: String, model: ChatModel) {
        if (byApps || asked || words.isBlank()) return
        asked = true
        val reply = try {
            withTimeoutOrNull(PLAN_MS) { model.complete(Prompts.role("task_stages"), listOf(Message(Role.User, listOf(Part.Text(words)), Author.User)), emptyList()) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val parts = reply?.parts?.filterIsInstance<Part.Text>()?.joinToString("") { it.text }?.let(::read) ?: return
        plan = parts
        moveTo(1)
    }

    /** Null when there is one thing wrong with it: half a plan would show a wrong count. */
    private fun read(raw: String): List<Stage>? {
        val json = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        if (json.length > MAX_PLAN_CHARS) return null
        val rows = runCatching { Json.parseToJsonElement(json) as? JsonArray }.getOrNull()?.takeIf { it.size in 1..MAX_STAGES } ?: return null
        val stages = rows.map { row ->
            fun text(name: String) = ((row as? JsonObject)?.get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            val goal = text("goal")?.takeIf { it.length in 1..MAX_GOAL && it.none(Char::isISOControl) }
            goal?.let { Stage(text("label").takeIf { it in StageApps.LABELS }.orEmpty(), it, apps.idOf(text("app"))) }
        }
        return stages.filterNotNull().takeIf { it.size == stages.size }
    }

    /** Reminds the model to say when it goes on to the next stage. Null when that can be seen, or there is none. */
    internal fun hint(): String? {
        val now = current ?: return null
        val next = plan.getOrNull(now.number) ?: return null
        if (byApps) return null
        return Feedback.format("stage_hint", "number" to now.number, "current" to JsonPrimitive(now.detail), "next" to now.number + 1, "goal" to JsonPrimitive(next.detail))
    }

    /** The model says it is at stage [number]. Only one step on counts. */
    internal fun reported(number: Int) {
        if (!byApps && number == current?.number?.plus(1) && number <= plan.size) moveTo(number)
    }

    /** A step that worked and led into the app of the next stage. */
    internal fun action(verb: Verb?, args: JsonObject, result: ToolExecution) {
        val now = current?.number ?: return
        val here = plan[now - 1].app ?: return
        val next = plan.getOrNull(now)?.app ?: return
        if (here == next || result.content["ok"] != JsonPrimitive(true)) return
        val place = result.place
        val at = when {
            place != null -> place.name.takeIf { place.kind == PlaceKind.App }
            verb == Verb.LaunchApp -> (args["package"] as? JsonPrimitive)?.content
            else -> null
        }
        if (at == next) moveTo(now + 1)
    }

    private fun moveTo(number: Int) {
        current = plan.getOrNull(number - 1)?.let { TaskStage(number, plan.size, it.label, it.detail) }
        changed()
    }

    private companion object {
        const val PLAN_MS = 6_000L
        const val MAX_PLAN_CHARS = 4096
        const val MAX_STAGES = 9
        const val MAX_GOAL = 64
    }
}
