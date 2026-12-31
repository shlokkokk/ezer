package com.shlok.ezer.core.engine.screen

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** What a step did to the screen: only the differences, or all of it when that is shorter to read. */
object InterfaceUpdate {
    private const val DEFAULT_ELEMENTS = 200
    /** Differences longer than this share of the whole are no help. */
    private const val MAX_DIFF_RATIO = 0.5

    /** [baseVisible]: the model still has [base] before it, so that differences to it make sense. */
    fun between(base: ModelSnapshot?, current: ModelSnapshot, baseVisible: Boolean, maxElements: Int = DEFAULT_ELEMENTS): JsonObject {
        val all = ScreenJson.elements(current.screen, Int.MAX_VALUE).first
        val whole = { full(current, all, maxElements) }
        if (base == null || !baseVisible || base.port.packageName != current.port.packageName || !UiTreeJson.sameWindows(base.screen, current.screen)) return whole()
        val was = ScreenJson.elements(base.screen, Int.MAX_VALUE).first.associate { it.jsonObject.word("ref") to it.jsonObject }
        val added = ArrayList<JsonObject>()
        val changed = ArrayList<JsonObject>()
        val seen = HashSet<String?>()
        for (e in all.map { it.jsonObject }) {
            val ref = e.word("ref").also(seen::add)
            val old = was[ref]
            when {
                old == null -> added += e
                old != e -> changed += if (old["name"] == e["name"]) e else JsonObject(e + ("was" to old.getValue("name")))
            }
        }
        val removed = was.filterKeys { it !in seen }.values.map { e -> JsonObject(listOf("ref", "name", "role").associateWith(e::getValue)) }
        val tree = if (current.screen.windows.isEmpty()) null else UiTreeJson.changes(base.screen, current.screen)
        val tooLong = listOf(added, removed, changed).sumOf { JsonArray(it).toString().length } > MAX_DIFF_RATIO * all.toString().length ||
            tree != null && tree.toString().length > MAX_DIFF_RATIO * UiTreeJson.windows(current.screen).toString().length
        if (tooLong) return whole()
        return buildJsonObject {
            put("snapshotId", current.snapshotId); put("base", base.snapshotId); put("currentApp", current.port.packageName); put("full", false)
            flags(current)
            put("added", JsonArray(added.take(maxElements))); put("removed", JsonArray(removed)); put("changed", JsonArray(changed.take((maxElements - added.size).coerceAtLeast(0))))
            put("unchanged", all.size - added.size - changed.size)
            if (added.size + changed.size > maxElements) put("truncated", true)
            tree?.let { put("treeChanges", it) }
        }
    }

    private fun full(current: ModelSnapshot, all: JsonArray, maxElements: Int) = buildJsonObject {
        put("snapshotId", current.snapshotId); put("currentApp", current.port.packageName); put("full", true)
        flags(current)
        put("elements", JsonArray(all.take(maxElements))); put("truncated", all.size > maxElements)
        if (current.screen.windows.isNotEmpty()) put("tree", UiTreeJson.windows(current.screen))
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.flags(s: ModelSnapshot) { if (s.port.changedDuringRead) put("screenChangedDuringRead", true) }

    private fun JsonObject.word(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
}
