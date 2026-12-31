package com.shlok.ezer.core.engine.agent.context

import com.shlok.ezer.core.engine.model.TokenEstimate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Writes the elements of a screen as tables, so that the names of the fields are there once. Only the model gets it so: everything else keeps the result as it is. */
internal object ScreenElementTable {
    const val KEY = "elementTables"
    private const val ELEMENTS = "elements"
    private val WORTH_IT = 180..2_000_000
    private const val FEWEST = 3

    fun hasRows(screen: JsonObject) = screen[ELEMENTS] is JsonArray || screen[KEY] is JsonArray

    fun text(result: JsonObject, enabled: Boolean): String {
        val plain = result.toString()
        if (!enabled || plain.length !in WORTH_IT || result["ok"] == JsonPrimitive(false)) return plain
        val inner = result["screen"] as? JsonObject
        val tables = tablesOf(inner ?: result) ?: return plain
        val short = (if (inner == null) tables else JsonObject(result + ("screen" to tables))).toString()
        return if (short.length <= plain.length * 0.94 && TokenEstimate.of(short) < TokenEstimate.of(plain)) short else plain
    }

    /** Null for anything but a whole screen. */
    private fun tablesOf(screen: JsonObject): JsonObject? {
        val whole = ("snapshotId" in screen || "currentApp" in screen) && KEY !in screen && "base" !in screen && screen["full"] != JsonPrimitive(false)
        val rows = (screen[ELEMENTS] as? JsonArray)?.takeIf { whole && it.size >= FEWEST } ?: return null
        val groups = mutableListOf<Pair<List<String>, MutableList<JsonArray>>>()
        for (row in rows) {
            val fields = row as? JsonObject ?: return null
            val names = fields.keys.toList()
            // Only neighbours with the same fields: a field that is missing is not one that is null.
            if (groups.lastOrNull()?.first != names) groups += names to mutableListOf()
            groups.last().second += JsonArray(fields.values.toList())
        }
        val tables = groups.map { (names, values) -> JsonObject(mapOf("columns" to JsonArray(names.map(::JsonPrimitive)), "rows" to JsonArray(values))) }
        return JsonObject(screen - ELEMENTS + (KEY to JsonArray(tables)))
    }
}
