package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.learn.replay.Anchors
import com.shlok.ezer.core.learn.replay.Route
import com.shlok.ezer.core.learn.replay.RouteStep
import com.shlok.ezer.core.learn.replay.Selector
import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.util.UUID

/** Turns the record of a task that went well into a way to go again. Whenever something about it is unclear there is none: the model can always do without. */
object RouteRecorder {
    /** The user took part, and will have to the next time as well. */
    private val WITH_THE_USER = setOf(Verb.AskUser, Verb.RequestConfirmation, Verb.AskForList, Verb.HandToUser)
    private val WAITED = setOf("waiting_input", "waiting_takeover", "no_answer")

    /** These hold for one screen only. */
    private val ONLY_THEN = setOf("ref", "snapshotId", "target")
    private const val SHORTEST_VALUE = 2

    fun record(goal: String, events: List<RunEvent>, nowMs: Long, tools: ToolIndex): Route? {
        if (events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull()?.outcome != "succeeded") return null
        val words = PageValues.plain(goal)
        // What looks like a place to fill in would be taken for one.
        if (Slots.isIn(words) || Spoiler(tools).let { events.any(it::spoils) }) return null
        val done = events.filterIsInstance<RunEvent.ActionTarget>().filter { it.effective && tools[it.tool]?.routable == true }
        if (done.isEmpty() || done.size > RouteStore.MAX_STEPS || done.any { it.protected }) return null

        val values = Values(words)
        val answers = events.filterIsInstance<RunEvent.ToolResult>().filter { it.callId != null }.associateBy { it.callId }
        val filled = done.map { a -> bind(a, answers[a.callId], values, tools) ?: return null }
        val places = values.places() ?: return null
        val steps = done.zip(filled) { a, (args, target) -> RouteStep(a.tool, args.toString(), target, values.without(a.before, a.target), values.without(a.after, null)) }
        val opened = done.filter { tools.verb(it.tool) == Verb.LaunchApp }.mapNotNull { Json.jsonObjectOrNull(it.argsJson)?.words("package") }
        val apps = (opened + done.flatMap { listOfNotNull(it.before.packageName, it.after.packageName) }).distinct()
        val template = PageValues.replaceSpans(goal, places.mapIndexed { i, place -> place to Slots.mark(i + 1) }, ours = true)
        return Route(UUID.randomUUID().toString(), template, places.size, apps, emptyMap(), steps, lastUsedMs = nowMs).takeIf { RouteCodec.encode(it).toByteArray().size <= RouteStore.MAX_BYTES }
    }

    /** The arguments and the target of one step, with places instead of what comes from the request. Null when it cannot be done again like that. */
    private fun bind(a: RunEvent.ActionTarget, answer: RunEvent.ToolResult?, values: Values, tools: ToolIndex): Pair<JsonObject, Selector?>? {
        val args = Json.jsonObjectOrNull(a.argsJson)?.filterKeys { it !in ONLY_THEN }?.toMutableMap() ?: return null
        if (args.any { (key, value) -> !(key == "text" && tools.verb(a.tool) == Verb.TypeText) && Slots.isIn(value.toString()) }) return null
        if (tools.verb(a.tool) == Verb.TypeText) {
            val text = args.words("text") ?: return null
            // Only what surely is no password, and only what the user said: anything else the model made up for that day.
            if (answer == null || !isHarmless(answer.resultJson) || text == Redactor.MASK) return null
            args["text"] = JsonPrimitive(values.place(text) ?: return null)
        }
        val on = a.target ?: return JsonObject(args) to null
        val target = when {
            on.name.isEmpty() -> on
            Slots.isIn(on.name) -> return null
            on.name in values.said -> on.copy(name = values.place(on.name) ?: return null)
            values.isPartOf(on.name) -> on.copy(name = "", uniqueAtRecord = false)
            else -> on
        }
        return JsonObject(args) to target
    }

    /** A long answer is cut in the record. Then the words have to do. */
    private fun isHarmless(answer: String): Boolean {
        val whole = Json.jsonObjectOrNull(answer) ?: return HARMLESS.containsMatchIn(answer)
        return (whole["secret"] as? JsonPrimitive)?.booleanOrNull == false
    }

    private fun Map<String, JsonElement>.words(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    /** What of the request is put in somewhere. */
    private class Values(val said: String) {
        private val found = mutableListOf<String>()

        /** The place for [value]. Null when it does not stand in the request exactly once. */
        fun place(value: String): String? {
            if (value !in found) {
                if (value.trim().length < SHORTEST_VALUE || Slots.occurrences(said, value) != 1) return null
                found += value
            }
            return Slots.mark(found.indexOf(value) + 1)
        }

        fun isPartOf(name: String) = found.any { it in name }

        /** Where they stand. Null when two of them share a piece. */
        fun places(): List<IntRange>? {
            val places = found.map { value -> said.indexOf(value).let { it until it + value.length } }
            return places.takeIf { it.sortedBy(IntRange::first).zipWithNext().all { (a, b) -> a.last < b.first } }
        }

        /** Words that are different the next time say nothing about the page. */
        fun without(a: Anchors, target: Selector?) = Anchors(a.packageName, a.texts.map(String::trim)
            .filter { text -> Landmarks.lasting(text) && text != target?.name?.trim() && found.none { it.trim() in text } }.distinct().take(Landmarks.PER_PAGE))
    }

    /** Whether something happened that a way without the model cannot have in it. */
    private class Spoiler(private val tools: ToolIndex) {
        private val routed = tools.names.mapNotNull { tools[it] }.filter { it.routable }.mapNotNull { it.capability }.toSet()

        fun spoils(e: RunEvent): Boolean = when (e) {
            is RunEvent.Takeover, is RunEvent.Confirmation -> true
            is RunEvent.State -> e.name in WAITED
            is RunEvent.Barrier -> e.kind == "payment"
            is RunEvent.ModelReply -> e.tool?.let(::outside) == true
            is RunEvent.ToolResult -> outside(e.tool) || PROTECTED.containsMatchIn(e.resultJson)
            is RunEvent.ActionTarget -> e.incomplete || outside(e.tool)
            else -> false
        }

        /** A tool that asks the user, or that belongs to a part no way leads through. */
        private fun outside(tool: String): Boolean {
            val t = tools[tool] ?: return false
            return t.verb in WITH_THE_USER || t.capability != null && t.capability !in routed
        }
    }

    private val HARMLESS = Regex("\"secret\"\\s*:\\s*false")

    /** Anywhere in the answer. */
    private val PROTECTED = Regex("\"protected\"\\s*:\\s*true|\"state\"\\s*:\\s*\"protected\"")
}
