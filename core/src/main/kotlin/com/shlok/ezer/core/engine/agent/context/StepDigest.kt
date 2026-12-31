package com.shlok.ezer.core.engine.agent.context

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Says in a line what a step was and how it went, and in two more what was said and read. */
internal class StepDigest(private val tools: ToolIndex) {
    private val looks = setOf(Verb.Observe, Verb.ListElements)

    fun line(step: Int, call: Part.ToolCall, round: List<Message>): String {
        val on = jsonObjectIn(call.argsJson.ifBlank { "{}" })?.let(::target)?.let { "(${clip(it)})" }.orEmpty()
        val result = results(round).find { it.callId == call.id }
        val o = result?.let { jsonObjectIn(it.content) }
        val inner = if (tools.verb(call.name) in looks) null else (o?.get("screen") as? JsonObject)?.get("screenshotId")
        val shot = ((inner ?: o?.get("screenshotId")) as? JsonPrimitive)?.contentOrNull?.let { " #$it" }.orEmpty()
        return "Step $step ${clip(call.name)}$on$shot → ${outcome(result, o)}"
    }

    private fun outcome(r: Part.ToolResult?, o: JsonObject?): String {
        if (r == null) return "no result"
        fun flag(name: String) = (o?.get(name) as? JsonPrimitive)?.booleanOrNull
        fun code(text: String?) = text?.takeIf { CODE.matches(it) } ?: "failed"
        return when {
            r.isError || flag("ok") == false -> code(if (o == null) r.content.trim() else o.text("error") ?: o.text("reason"))
            flag("changed") == false -> "no change"
            else -> "applied"
        }
    }

    /** What a step was done to. */
    private fun target(args: JsonObject): String? {
        TARGETS.firstNotNullOfOrNull { name -> args.text(name)?.takeIf(String::isNotBlank) }?.let { return it }
        return args.text("x")?.let { x -> args.text("y")?.let { y -> "$x,$y" } }
    }

    /** [room] in characters. [round]: as it was, not shortened. */
    fun note(round: List<Message>, room: Int): List<String> {
        val said = round.first().parts.filterIsInstance<Part.Text>().joinToString(" ") { it.text }.inOneLine().takeIf(String::isNotEmpty)?.cut(minOf(SAID_CHARS, room / 2))
        val left = room - (said?.length ?: 0)
        val read = LinkedHashSet<String>()
        for (r in results(round)) {
            val o = jsonObjectIn(r.content)
            if (r.isError || (o?.get("ok") as? JsonPrimitive)?.booleanOrNull == false) continue
            if (o != null) gather(o, null, read) else r.content.inOneLine().let { if (it.isNotEmpty()) read += it }
        }
        return listOfNotNull(said?.let { "  said: $it" }, read.takeIf { it.isNotEmpty() && left > 0 }?.let { "  read: " + it.joinToString(" | ").cut(left) })
    }

    private fun gather(e: JsonElement, name: String?, into: MutableSet<String>) {
        if (name in NO_TEXT) return
        when (e) {
            is JsonPrimitive -> if (e.isString) e.content.inOneLine().let { if (it.length > 1 && it.any(Char::isLetterOrDigit)) into += it }
            is JsonArray -> e.forEach { gather(it, name, into) }
            is JsonObject -> {
                val columns = e["columns"] as? JsonArray
                val rows = e["rows"] as? JsonArray
                if (columns == null || rows == null) e.forEach { (k, v) -> gather(v, k, into) }
                else for (row in rows) (row as? JsonArray)?.forEachIndexed { i, v -> gather(v, (columns.getOrNull(i) as? JsonPrimitive)?.contentOrNull, into) }
            }
        }
    }

    private fun results(round: List<Message>) = round.flatMap { it.parts }.filterIsInstance<Part.ToolResult>()
    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull
    private fun String.inOneLine() = replace('\n', ' ').trim()
    private fun String.cut(max: Int) = if (length > max) takeWhole(max) + "…" else this
    private fun clip(s: String) = s.inOneLine().cut(TARGET_CHARS)

    private companion object {
        const val TARGET_CHARS = 20
        const val SAID_CHARS = 200
        val CODE = Regex("[a-z][a-z0-9_:]{0,63}")
        val TARGETS = listOf("target", "text", "package", "query", "direction", "key", "name", "ref", "seconds")

        /** Fields that say nothing about what a page or a file said. */
        val NO_TEXT = setOf(
            "ok", "changed", "error", "reason", "recoverable", "exitCode", "snapshotId", "screenshotId", "imageId", "base", "full",
            "ref", "id", "resourceId", "bounds", "class", "className", "role", "columns", "nextOffset",
        )
    }
}
