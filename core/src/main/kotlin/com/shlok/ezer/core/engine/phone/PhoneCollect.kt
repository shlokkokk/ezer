package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.engine.screen.session.session
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** Reads a list or a conversation that is longer than the screen. */
internal object PhoneCollect : PhoneTool(
    "phone_collect", Verb.Collect, Risk.Write, "Collect across screens",
    linkedMapOf(
        "direction" to str("Direction of newer content: up or down.", UP_DOWN), "pages" to int("Maximum screens to inspect, 1-30 (default 10).", 1, 30),
        "maxItems" to int("Maximum lines to return, 1-1000 (default 300).", 1, 1_000),
        "fromY" to int("Top of the content area, normalized 0-999 (default 50).", 0, 999), "toY" to int("Bottom of the content area, normalized 0-999 (default 950).", 0, 999),
    ),
    required = listOf("direction"),
) {
    override val composite get() = true

    private class Line(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int) {
        fun overlaps(o: Line) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
    }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val direction = a.str("direction")?.takeIf { it in UP_DOWN } ?: return plain("invalid_direction")
        val pages = a.int("pages", 1, 30) ?: 10
        val most = a.int("maxItems", 1, 1_000) ?: 300
        val from = a.int("fromY", 0, 999) ?: 50
        val to = a.int("toY", 0, 999) ?: 950
        if (from >= to) return plain("invalid_region")
        val steps = ctx.steps() ?: return plain("actions_unavailable")
        return ctx.session.textOnly { collect(steps, direction, pages, most, from, to) }
    }

    private suspend fun collect(steps: Steps, direction: String, pages: Int, most: Int, from: Int, to: Int): ToolExecution {
        var lines = emptyList<String>()
        var app: String? = null
        var snapshot: String? = null
        var read = 0
        var scrolls = 0
        var nothingNew = 0
        var why = "page_limit"
        while (true) {
            val screen = steps.run("phone_list_elements")
            if (!screen.flag("ok")) { why = screen.text("error") ?: "read_failed"; break }
            val seen = screen.list("visibleText")
            if (screen.flag("protected") || seen.isEmpty() && (screen["readable"] == JsonPrimitive(false) || screen.given("imageReason"))) { why = "screen_needs_review"; break }
            val current = screen.text("currentApp")
            if (current == null) { why = "no_app_open"; break }
            if (app != null && app != current) { why = "app_switched"; break }
            app = current
            snapshot = screen.text("snapshotId")
            read++
            val page = lines(screen, seen, from, to)
            val more = if (direction == "down") ScreenSearch.appendPage(lines, page) else ScreenSearch.prependPage(lines, page)
            nothingNew = if (more.size == lines.size) nothingNew + 1 else 0
            lines = more
            if (lines.size >= most) { why = "item_limit"; break }
            if (nothingNew >= 2) { why = "no_new_content"; break }
            if (read >= pages) break
            val way = mapOf("direction" to JsonPrimitive(direction), "amount" to JsonPrimitive(3))
            var moved = steps.run("phone_scroll", JsonObject(way))
            // Some lists do not know how to scroll, but follow a finger.
            if (moved.text("error") == "action_failed") moved = steps.run("phone_scroll", JsonObject(way + mapOf("x" to JsonPrimitive(500), "y" to JsonPrimitive((from + to) / 2))))
            if (!moved.flag("ok")) { why = moved.text("error") ?: "scroll_failed"; break }
            scrolls++
        }
        val kept = lines.take(most)
        val text = kept.joinToString("\n")
        val cut = text.replace(Untrusted.CLOSE, "<\\/untrusted>").length > MAX_CHARS - Untrusted.OVERHEAD
        return ToolExecution(buildJsonObject {
            put("ok", read > 0)
            if (read == 0) put("error", why)
            put("currentApp", app); put("pagesInspected", read); put("scrolls", scrolls); put("items", kept.size); put("stoppedBecause", why)
            put("truncated", lines.size > most || cut)
            put("text", Untrusted.wrapWithin(text, MAX_CHARS))
            snapshot?.let { put("snapshotId", it) }
        })
    }

    /** What the screen says between [from] and [to], in the order one would read it. */
    private fun lines(screen: JsonObject, seen: List<JsonObject>, from: Int, to: Int): List<String> {
        val secret = HashSet<String>()
        fun look(node: JsonObject) { if (node.flag("secret")) node.text("ref")?.let(secret::add); node.list("children").forEach(::look) }
        screen.list("tree").forEach { it.list("nodes").forEach(::look) }
        val elements = screen.list("elements").filterNot { it.flag("secret") || it.text("ref") in secret }.mapNotNull { e ->
            val center = e["center"] as? JsonObject ?: return@mapNotNull null
            val x = center.whole("x") ?: return@mapNotNull null
            val y = center.whole("y") ?: return@mapNotNull null
            val size = e.wholes("size").takeIf { it.size == 2 } ?: listOf(0, 0)
            line(e.text("name"), x - size[0] / 2, y - size[1] / 2, x + size[0] / 2, y + size[1] / 2)
        }
        val read = seen.mapNotNull { t -> t.wholes("bounds").takeIf { it.size == 4 }?.let { line(t.text("text"), it[0], it[1], it[2], it[3]) } }
        val kept = ArrayList<Line>()
        for (l in (elements + read).filter { (it.top + it.bottom) / 2 in from..to }.sortedWith(compareBy({ it.top }, { it.left }))) {
            if (kept.none { it.text == l.text && it.overlaps(l) }) kept += l
        }
        return kept.map { it.text }
    }

    private fun line(text: String?, left: Int, top: Int, right: Int, bottom: Int) = text?.replace(SPACES, " ")?.trim()?.takeIf { it.isNotEmpty() }?.let { Line(it, left, top, right, bottom) }

    private const val MAX_CHARS = 50_000
    private val SPACES = Regex("\\s+")
}

internal fun JsonObject.whole(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.wholes(key: String): List<Int> = (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull }
