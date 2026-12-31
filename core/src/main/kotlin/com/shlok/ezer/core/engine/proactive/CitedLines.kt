package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.engine.model.ModelJson.field
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads an answer of the model that is a list of sentences, each with the ids of what it was made from. A sentence without a source that was
 * really shown to the model is thrown away, because nothing would ever delete it.
 */
internal object CitedLines {
    /** [brief] is the overview, and only there when every line that was read could be used. */
    class Parsed(val lines: List<NoteSignal>, val dropped: Map<NoteDrop, Int>, val brief: String? = null)

    /** Longest line looked at. Secrets are searched for in it before it is cut to its real length. */
    private const val ROOM = 1_000

    /** The result is null when the answer has no list at all. */
    fun parse(raw: String, key: String, idPrefix: String, count: Int, maxItems: Int, maxLen: Int): Parsed? {
        if (raw.length > ReplyJson.MAX_CHARS) return null
        val answer = (ReplyJson.ending(ReplyJson.normalise(raw)) as? ReplyJson.Ending.Value)?.element
        val items = when (answer) {
            is JsonArray -> answer
            is JsonObject -> answer.field(key) as? JsonArray
            else -> null
        } ?: return null
        if (items.isNotEmpty() && items.none { it is JsonObject }) return null

        val lines = ArrayList<NoteSignal>()
        val dropped = LinkedHashMap<NoteDrop, Int>()
        for ((i, item) in items.withIndex()) {
            val line = if (i < maxItems) read(item, idPrefix, count, maxLen) else Line.No(NoteDrop.OverLimit)
            when (line) {
                is Line.Yes -> lines += line.signal
                is Line.No -> dropped.merge(line.reason, 1, Int::plus)
            }
        }
        val whole = lines.isNotEmpty() && (dropped.keys - NoteDrop.OverLimit).isEmpty()
        val brief = (answer as? JsonObject)?.field("brief").string().takeIf { whole }
        return Parsed(lines, dropped, brief?.let(LearnText::brief))
    }

    private sealed interface Line {
        class Yes(val signal: NoteSignal) : Line
        class No(val reason: NoteDrop) : Line
    }

    private fun read(item: JsonElement, prefix: String, count: Int, maxLen: Int): Line {
        if (item !is JsonObject) return Line.No(NoteDrop.Malformed)
        val ids = (item.field("ids") as? JsonArray).orEmpty().map { index(it.string()?.trim(), prefix, count) }
        if (null in ids) return Line.No(NoteDrop.UnknownId)
        if (ids.isEmpty()) return Line.No(NoteDrop.NoIds)
        val full = NoticeFilter.clean(item.field("text").string().orEmpty(), ROOM)
        if (LearnText.sensitive(full)) return Line.No(NoteDrop.Sensitive)
        val text = NoticeFilter.cap(full, maxLen).trim()
        return if (text.isEmpty()) Line.No(NoteDrop.Malformed) else Line.Yes(NoteSignal(ids.filterNotNull().distinct(), text))
    }

    private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content

    fun id(prefix: String, index: Int): String = prefix + (index + 1)

    /** Only an id written exactly as [id] writes it counts: "n1", not "n01". */
    private fun index(id: String?, prefix: String, count: Int): Int? {
        val i = (id?.removePrefix(prefix)?.toIntOrNull() ?: return null) - 1
        return i.takeIf { it in 0 until count && id(prefix, it) == id }
    }
}
