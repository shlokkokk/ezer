package com.shlok.ezer.core.engine.proactive

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

internal object CitedLines {
    class Parsed(
        val lines: List<NoteSignal>,
        val dropped: Map<NoteDrop, Int>,
        val brief: String?,
    )

    fun id(prefix: String, index: Int): String = "$prefix${index + 1}"

    fun parse(
        raw: String,
        prefix: String,
        idField: String,
        itemCount: Int,
        maxLines: Int,
        maxLineChars: Int,
        key: String = "lines",
    ): Parsed? {
        val ending = ReplyJson.ending(raw)
        val element = (ending as? ReplyJson.Ending.Value)?.element ?: return null
        val obj = element as? JsonObject
        val arr = when (element) {
            is JsonArray -> element
            is JsonObject -> element[key] as? JsonArray ?: return null
            else -> return null
        }

        val validIds = HashMap<String, Int>(itemCount)
        for (i in 0 until itemCount) {
            validIds[id(prefix, i)] = i
        }

        val lines = ArrayList<NoteSignal>()
        val dropped = LinkedHashMap<NoteDrop, Int>()
        fun drop(why: NoteDrop) {
            dropped[why] = (dropped[why] ?: 0) + 1
        }

        for (item in arr) {
            if (lines.size >= maxLines) {
                drop(NoteDrop.OverLimit)
                continue
            }
            val row = item as? JsonObject ?: run { drop(NoteDrop.Malformed); continue }
            val textRaw = (row["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: run {
                drop(NoteDrop.Malformed)
                continue
            }
            val cleaned = NoticeFilter.clean(textRaw, maxLineChars)
            if (cleaned.isEmpty()) {
                drop(NoteDrop.Malformed)
                continue
            }
            if (LearnText.sensitive(cleaned)) {
                drop(NoteDrop.Sensitive)
                continue
            }
            val idArr = (row["ids"] as? JsonArray) ?: (row[idField] as? JsonArray) ?: run { drop(NoteDrop.NoIds); continue }
            if (idArr.isEmpty()) {
                drop(NoteDrop.NoIds)
                continue
            }
            val indices = LinkedHashSet<Int>()
            var unknown = false
            for (el in idArr) {
                val s = try { el.jsonPrimitive.takeIf { it.isString }?.content } catch (_: Exception) { null }
                val idx = s?.let { validIds[it] }
                if (idx == null) {
                    unknown = true
                    break
                }
                indices.add(idx)
            }
            if (unknown) {
                drop(NoteDrop.UnknownId)
                continue
            }
            if (indices.isEmpty()) {
                drop(NoteDrop.NoIds)
                continue
            }
            lines.add(NoteSignal(indices.toList(), cleaned))
        }

        val anyNonLimitDrop = dropped.keys.any { it != NoteDrop.OverLimit }
        val briefRaw = obj?.let { (it["brief"] as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        val brief = if (anyNonLimitDrop || briefRaw.isNullOrBlank()) null else LearnText.brief(briefRaw)
        return Parsed(lines, dropped, brief)
    }
}
