package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.engine.screen.session.session
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The same steps for every item of a list, also for those that only show up when it is scrolled. */
internal object DoEach : PhoneTool(
    "do_each", Verb.DoEach, Risk.Write, null,
    linkedMapOf(
        "item" to buildJsonObject {
            put("type", "object"); put("description", "How to recognize one list item on the current screen.")
            put("properties", buildJsonObject {
                put("role", str("Accessibility role each item has (e.g. Button, ViewGroup)."))
                put("text", str("Substring every item's label contains."))
                put("resourceId", str("Substring of the items' resource id."))
            })
            put("additionalProperties", false)
        },
        "body" to buildJsonObject {
            put("type", "array"); put("minItems", 1); put("maxItems", MAX_STEPS)
            put("description", "Steps to run for ONE item, in order. Use \"@item\" as targetText to act on the current item. End with the step that returns to the list (usually back) when each body opens an item.")
            put("items", stepSchema(OPERATIONS - "launch", leaveOut = setOf("cold")))
        },
        "on_error" to choice(listOf("stop", "skip"), "When one item's body fails: stop (default; report and leave the rest) or skip (mark done and continue)."),
        "reveal" to choice(listOf("scroll", "none"), "How to find more items when the visible ones are done: scroll (default) or none."),
        "max_items" to buildJsonObject { put("type", "integer"); put("minimum", 1); put("maximum", 50); put("description", "Safety cap on items processed per call (default 20).") },
    ),
    required = listOf("item", "body"),
) {
    override val composite get() = true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val item = a.o["item"] as? JsonObject ?: throw ArgError("item", "must be an object")
        fun part(name: String) = item.text(name)?.takeIf { it.isNotBlank() }
        val query = ScreenSearch.Query(part("text"), part("resourceId"))
        val role = part("role")
        if (query.empty && role == null) throw ArgError("item", "need role, text or resourceId")
        val body = a.o["body"] as? JsonArray ?: throw ArgError("body", "must be an array")
        if (body.size !in 1..MAX_STEPS) throw ArgError("body", "must have 1-$MAX_STEPS steps")
        val commands = body.map { it as? JsonObject ?: throw ArgError("body", "must be an object") }
        val skip = a.choice("on_error", "stop", "skip") == "skip"
        val scroll = a.choice("reveal", "scroll", "none") == "scroll"
        val most = a.int("max_items", 1, 50) ?: 20
        val steps = ctx.steps() ?: return plain("actions_unavailable")
        return ctx.session.textOnly { each(Work(query, role, commands, skip, scroll, most), steps, ctx) }
    }

    private class Work(val query: ScreenSearch.Query, val role: String?, val body: List<JsonObject>, val skip: Boolean, val scroll: Boolean, val most: Int)

    private suspend fun each(work: Work, steps: Steps, ctx: ToolContext): ToolExecution {
        val handled = HashSet<String>()
        val results = ArrayList<Pair<String, Boolean>>()
        var stoppedAt: String? = null
        var why: String? = null
        var last: List<Any?>? = null
        var without = 0
        while (why == null) {
            val screen = ctx.readText() ?: break
            val found = ScreenSearch.find(screen, work.query, Int.MAX_VALUE)
            val next = found.list("matches").firstOrNull { it.hasRole(work.role) && it.known() !in handled }
            if (next == null) {
                val shows = screen.shows()
                // The last scroll moved nothing, so this is the end of the list.
                if (!work.scroll || shows == last || ++without > SCREENS_WITHOUT) break
                last = shows
                if (!steps.run("phone_scroll", buildJsonObject { put("direction", "down"); put("amount", 3) }).flag("ok")) break
                continue
            }
            last = null
            without = 0
            if (results.size >= work.most) { why = "max_items_reached"; break }
            val name = next.known()
            handled += name
            val ok = steps.run("phone_run", buildJsonObject { put("commands", JsonArray(work.body.map { onItem(it, next, found) })) }).flag("ok")
            results += name to ok
            if (!ok && !work.skip) { why = "item_failed"; stoppedAt = name }
        }
        return ToolExecution(buildJsonObject {
            put("ok", why == null)
            put("done", results.count { it.second }); put("failed", results.count { !it.second })
            stoppedAt?.let { put("stoppedAt", it) }
            why?.let { put("reason", it) }
            put("perItem", JsonArray(results.map { (name, ok) -> buildJsonObject { put("item", name); put("ok", ok) } }))
        })
    }

    private fun onItem(step: JsonObject, item: JsonObject, found: JsonObject): JsonObject =
        if (step.text("targetText") != ITEM) step
        else JsonObject(step - "targetText" + (item.reference()?.let { mapOf("ref" to JsonPrimitive(it), "snapshotId" to found.getValue("snapshotId")) } ?: item.middle()))

    /** As the screen names it or without the package in front: Button and not ImageButton. */
    private fun JsonObject.hasRole(wanted: String?): Boolean = wanted == null || text("role").orEmpty().let { it == wanted || it.substringAfterLast('.').equals(wanted.substringAfterLast('.'), ignoreCase = true) }

    private fun JsonObject.reference(): String? = text("actionRef") ?: text("ref")

    /** An item without a ref can still be touched. */
    private fun JsonObject.middle() = wholes("bounds").let { (left, top, right, bottom) -> mapOf("x" to JsonPrimitive((left + right) / 2), "y" to JsonPrimitive((top + bottom) / 2)) }

    /** How an item is recognised after the list has moved. */
    private fun JsonObject.known(): String = "${text("role")}|${text("name").orEmpty()}"

    private const val ITEM = "@item"

    /** Some lists never end. */
    private const val SCREENS_WITHOUT = 10
}

private fun choice(options: List<String>, what: String) = buildJsonObject {
    put("type", "string"); put("enum", JsonArray(options.map(::JsonPrimitive))); put("description", what)
}

private fun Args.choice(name: String, first: String, second: String): String = (str(name) ?: first).also { if (it != first && it != second) throw ArgError(name, "must be $first or $second") }
