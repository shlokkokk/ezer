package com.shlok.ezer.core.engine.agent.progress

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/** Reads what a model reports about its progress, in its text between `<task_progress>` tags or as a call. */
internal object CompletionPlanBlock {
    private const val OPEN = "<task_progress>"
    private val BLOCK = Regex("$OPEN(.*?)</task_progress>", RegexOption.DOT_MATCHES_ALL)

    /** Some models leave the tag away and write only what belongs inside. */
    private val BARE_METRIC = Regex("<metric>\\s*\\{[^\\{\\}]*(?:\\}(?:\\s*</metric>)?|$)")
    private const val MAX_BLOCK = 8_000
    private const val MAX_GOALS = 12
    private const val MAX_GOAL = 300

    /** [text]: without the report. [stage]: null also when several are named. */
    class Extracted(val text: String, val updates: List<CompletionUpdate>, val errors: List<String>, val stage: Int?)

    /** What of [text] may be shown while it is still written: also half a tag at the end is none of the user's business. */
    fun visible(text: String): String {
        val without = BARE_METRIC.replace(BLOCK.replace(text, ""), "")
        return without.substring(0, unfinished(without) ?: without.length)
    }

    private fun unfinished(text: String): Int? {
        text.indexOf(OPEN).let { if (it >= 0) return it }
        val last = text.lastIndexOf('<')
        return last.takeIf { it in 0..text.length - 2 && OPEN.startsWith(text.substring(it)) }
    }

    fun extract(text: String): Extracted {
        val open = unfinished(BLOCK.replace(text, "")) != null
        return read(visible(text).trim(), BLOCK.findAll(text).map { it.groupValues[1].trim() }.toList(), if (open) listOf("unclosed task_progress block") else emptyList())
    }

    fun fromCall(body: String): Extracted = read("", listOf(body), emptyList())

    private fun read(text: String, bodies: List<String>, problems: List<String>): Extracted {
        val updates = mutableListOf<CompletionUpdate>()
        val errors = mutableListOf<String>()
        val stages = mutableSetOf<Int>()
        for (body in bodies) try {
            require(body.length <= MAX_BLOCK) { "task_progress block is too long" }
            val root = Json.parseToJsonElement(body) as? JsonObject ?: wrong("task_progress must be a JSON object")
            val stage = root["stage"]
            // A report may name only the stage.
            if (stage == null || root.size > 1) updates += update(Fields(root - "stage"))
            if (stage != null) stages += (stage as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it > 0 } ?: wrong("invalid stage ordinal")
        } catch (e: IllegalArgumentException) {
            errors += e.message ?: "invalid task_progress block"
        }
        return Extracted(text, updates, errors + problems, stages.singleOrNull())
    }

    private fun wrong(why: String): Nothing = throw IllegalArgumentException(why)

    private class Fields(private val of: Map<String, JsonElement>) {
        fun only(vararg names: String, why: () -> String) = require(of.keys.all { it in names }, why)
        val isEmpty get() = of.isEmpty()
        val names get() = of.keys
        operator fun get(name: String) = of[name]
        fun string(name: String): String? = of[name]?.let { v -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: wrong("$name must be a string") }
        fun int(name: String): Int? = of[name]?.let { v -> (v as? JsonPrimitive)?.intOrNull ?: wrong("$name must be an integer") }
        fun list(name: String): List<JsonElement>? = of[name]?.let { v -> v as? JsonArray ?: wrong("$name must be an array") }
    }

    private fun update(f: Fields): CompletionUpdate {
        f.only("criteria", "metric", "complete", "confirmed") { "unknown task_progress field" }
        val goals = f.list("criteria")?.also { require(it.size in 1..MAX_GOALS) { "criteria must contain 1..$MAX_GOALS items" } }?.map(::goal)
        val confirmed = f.list("confirmed").orEmpty().also { require(it.size <= MAX_GOALS) { "too many confirmations" } }.map(::confirmation).toSet()
        val metric = f["metric"]?.let { metric(Fields(it as? JsonObject ?: wrong("metric must be an object"))) }
        val complete = f["complete"]?.let { (it as? JsonPrimitive)?.booleanOrNull ?: wrong("complete must be boolean") }
        require(goals != null || metric != null || complete != null || confirmed.isNotEmpty()) { "empty task_progress update" }
        return CompletionUpdate(goals, metric, complete, confirmed)
    }

    private fun goal(v: JsonElement): String {
        val text = (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: wrong("criterion must be a string")
        return text.also { require(it.length in 1..MAX_GOAL) { "criterion is empty or too long" } }
    }

    /** A goal is only confirmed with what shows it. */
    private fun confirmation(v: JsonElement): Int {
        val f = Fields(v as? JsonObject ?: wrong("invalid confirmation"))
        require(f.names == setOf("id", "evidence")) { "confirmation needs id and evidence" }
        require(f.string("evidence").orEmpty().trim().length in 1..MAX_GOAL) { "missing or oversized evidence" }
        return f.int("id")!!
    }

    private fun metric(f: Fields): MetricUpdate {
        f.only("name", "done", "total", "boundary", "scope") { "unknown metric field" }
        require(!f.isEmpty) { "metric must not be empty" }
        val part = f.string("scope")?.let { if (it == "part" || it == "task") it == "part" else wrong("unknown metric scope") }
        val u = MetricUpdate(f.string("name"), f.int("done"), f.int("total"), f.string("boundary"), part)
        // The same rules as for the metric itself, so that a wrong report is turned down as a whole.
        ProgressMetric(u.name ?: "-", u.done, u.total, u.boundary)
        return u
    }
}
