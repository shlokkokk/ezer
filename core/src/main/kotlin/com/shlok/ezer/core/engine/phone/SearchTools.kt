package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import com.shlok.ezer.core.engine.screen.session.session
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal val UP_DOWN = listOf("up", "down")

/** Reads the screen as text only. Null: it could not be read. */
internal suspend fun ToolContext.readText(): ScreenSnapshot? =
    if (session.observe(withImage = false, recordFrame = false).worked) session.lastSnapshot else null

private fun Args.query() = ScreenSearch.Query(str("text", max = 200), str("resourceId", max = 200), str("role", max = 100))

internal object PhoneQuery : PhoneTool(
    "phone_query", Verb.Query, Risk.Read, "Find on screen",
    linkedMapOf(
        "text" to str("Case-insensitive text or accessibility description to find."), "resourceId" to str("Full or partial Android resource ID to find."),
        "role" to str("Full or partial accessibility class or role to find."), "limit" to int("Maximum results, default 30.", 1, 100),
    ),
) {
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val query = a.query()
        val limit = a.int("limit", 1, 100) ?: 30
        val read = ctx.session.observe(withImage = false, recordFrame = false)
        val screen = ctx.session.lastSnapshot
        if (!read.worked || screen == null) return read
        return ToolExecution(JsonObject(mapOf("ok" to JsonPrimitive(true)) + ScreenSearch.find(screen, query, limit)), observations = read.observations)
    }
}

internal object PhoneFind : PhoneTool(
    "phone_find", Verb.PhoneFind, Risk.Write, "Scroll to find",
    linkedMapOf(
        "text" to str("Text or accessibility description to find."), "resourceId" to str("Full or partial Android resource ID."), "role" to str("Full or partial role or class."),
        "direction" to str("Where the target is: up or down.", UP_DOWN), "maxScrolls" to int("Maximum scrolls before returning, 1-200 (default 30).", 1, 200),
    ),
    required = listOf("direction"),
) {
    override val composite get() = true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val query = a.query()
        if (query.empty) throw ArgError("text", "give a target")
        val direction = a.str("direction")!!.takeIf { it in UP_DOWN } ?: throw ArgError("direction", "must be up or down")
        val most = a.int("maxScrolls", 1, 200) ?: 30
        val steps = ctx.steps() ?: return plain("actions_unavailable")
        return ctx.session.textOnly {
            var scrolls = 0
            var app: String? = null
            var seen: JsonObject? = null
            var last: List<Any?>? = null
            var same = 0
            var why: String
            while (true) {
                val screen = ctx.readText()
                if (screen == null) { why = "read_failed"; break }
                if (screen.protected || !screen.hasWindow || screen.appInFront == null) { why = "screen_needs_review"; break }
                if (app != null && app != screen.appInFront) { why = "app_switched"; break }
                app = screen.appInFront
                val found = ScreenSearch.find(screen, query, SHOWN)
                seen = found
                if (found["total"] != JsonPrimitive(0)) { why = "found"; break }
                val shows = screen.shows()
                same = if (shows == last) same + 1 else 0
                last = shows
                if (same >= 2) { why = "content_unchanged"; break }
                if (scrolls >= most) { why = "scroll_limit"; break }
                val moved = steps.run("phone_scroll", buildJsonObject { put("direction", direction); put("amount", 3) })
                if (!moved.flag("ok")) { why = moved.text("error") ?: "scroll_failed"; break }
                scrolls++
            }
            ToolExecution(JsonObject(seen.orEmpty() + buildJsonObject {
                put("ok", why == "found"); put("found", why == "found"); put("stoppedBecause", why); put("scrolls", scrolls)
            }))
        }
    }

    private const val SHOWN = 20
}

/** Everything that would look different after a scroll. */
internal fun ScreenSnapshot.shows(): List<Any?> =
    if (windows.isEmpty()) elements.map { listOf(it.role, it.name, it.bounds, it.resourceId) }
    else nodes().map { listOf(it.role, it.text, it.description, it.bounds, it.resourceId) }.toList()

internal object PhoneExtract : PhoneTool(
    "phone_extract", Verb.PhoneExtract, Risk.Read, "Extract screen data",
    linkedMapOf("mode" to str("text, list, or form.", MODES), "maxItems" to int("Maximum records, 1-200 (default 100).", 1, 200)), required = listOf("mode"),
) {
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val mode = a.str("mode")!!.takeIf { it in MODES } ?: throw ArgError("mode", "must be text, list, or form")
        val most = a.int("maxItems", 1, 200) ?: 100
        return ctx.session.textOnly {
            val screen = ctx.readText() ?: return@textOnly plain("read_failed")
            val all = when (mode) { "text" -> texts(screen); "form" -> fields(screen); else -> rows(screen) }.take(most + 1).toList()
            ok {
                put("mode", mode); put("snapshotId", screen.snapshotId); put("currentApp", screen.appInFront)
                put("items", JsonArray(all.take(most))); put("count", minOf(all.size, most)); put("truncated", all.size > most)
            }
        }
    }

    private fun texts(screen: ScreenSnapshot): Sequence<JsonObject> {
        return walk(screen).flatMap { (node, parents) ->
            node.words().map { words -> buildJsonObject { put("text", words.take(LONGEST)); node.ref?.let { put("ref", it) }; parents(parents) } }
        }.distinct()
    }

    private fun fields(screen: ScreenSnapshot): Sequence<JsonObject> = walk(screen).filter { it.first.editable }.map { (node, parents) ->
        buildJsonObject {
            put("role", node.role); put("secret", node.secret)
            node.ref?.let { put("ref", it) }
            node.resourceId?.let { put("resourceId", it) }
            node.hintText?.let { put("hint", it) }
            if (!node.secret) node.text?.let { put("value", it) }
            parents(parents)
        }
    }

    /** A list inside a row belongs to the row. */
    private fun rows(screen: ScreenSnapshot): Sequence<JsonObject> {
        fun lists(node: UiTreeNode): Sequence<UiTreeNode> = if (node.scrollable || LISTS.any { it in node.role }) node.children.asSequence() else node.children.asSequence().flatMap(::lists)
        return screen.windows.asSequence().flatMap { it.nodes.asSequence() }.flatMap(::lists).mapNotNull { row ->
            val texts = row.all().flatMap { it.words() }.distinct().toList()
            if (texts.isEmpty()) null else buildJsonObject {
                put("texts", JsonArray(texts.map(::JsonPrimitive)))
                row.ref?.let { put("ref", it) }
                put("bounds", JsonArray(row.bounds.map(::JsonPrimitive)))
            }
        }
    }

    private fun walk(screen: ScreenSnapshot): Sequence<Pair<UiTreeNode, List<String>>> {
        fun visit(node: UiTreeNode, parents: List<String>): Sequence<Pair<UiTreeNode, List<String>>> = sequence {
            yield(node to parents)
            val inside = parents + listOfNotNull(node.words().firstOrNull()?.take(100))
            node.children.forEach { yieldAll(visit(it, inside)) }
        }
        return screen.windows.asSequence().flatMap { w -> w.nodes.asSequence().flatMap { visit(it, listOfNotNull(w.title)) } }
    }

    private fun UiTreeNode.words(): Sequence<String> = if (secret) emptySequence() else sequenceOf(text, description).filterNotNull().filter { it.isNotBlank() }
    private fun JsonObjectBuilder.parents(all: List<String>) { put("parents", JsonArray(all.takeLast(PARENTS).map(::JsonPrimitive))) }

    private const val LONGEST = 2_000
    private const val PARENTS = 6
    private val LISTS = listOf("RecyclerView", "ListView")
}

private val MODES = listOf("text", "list", "form")
