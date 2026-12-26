package com.shlok.ezer.core.engine.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Packs repeated-schema `elements` arrays (>= 3 objects) into compact `elementTables`
 * (`columns` + `rows`) when raw length is in 180..2_000_000, `ok != false`,
 * packed length <= 0.94 * raw length, and token estimate strictly drops.
 */
object ScreenElementTable {
    const val MIN_LENGTH = 180
    const val MAX_LENGTH = 2_000_000
    const val MIN_ELEMENTS = 3
    const val MAX_RATIO = 0.94

    private val json = Json { ignoreUnknownKeys = true }

    fun text(raw: String): String {
        if (raw.length !in MIN_LENGTH..MAX_LENGTH) return raw
        val obj = try {
            json.parseToJsonElement(raw) as? JsonObject ?: return raw
        } catch (_: Exception) {
            return raw
        }
        val packed = pack(obj) ?: return raw
        val packedText = packed.toString()
        if (packedText.length > (raw.length * MAX_RATIO)) return raw
        if (TokenEstimate.of(packedText) >= TokenEstimate.of(raw)) return raw
        return packedText
    }

    fun pack(obj: JsonObject): JsonObject? {
        if (obj["ok"]?.let { it is JsonPrimitive && it.booleanOrNull == false } == true) return null
        val elements = obj["elements"] as? JsonArray ?: return null
        if (elements.size < MIN_ELEMENTS) return null

        val rows = elements.map { it as? JsonObject ?: return null }
        val columns = LinkedHashSet<String>()
        for (row in rows) {
            columns.addAll(row.keys)
        }
        if (columns.isEmpty()) return null
        val colList = columns.toList()

        val table = buildJsonObject {
            put("columns", buildJsonArray { colList.forEach { add(JsonPrimitive(it)) } })
            put("rows", buildJsonArray {
                for (row in rows) {
                    add(buildJsonArray {
                        for (col in colList) {
                            add(row[col] ?: JsonNull)
                        }
                    })
                }
            })
        }

        val updated = LinkedHashMap<String, JsonElement>(obj.size)
        for ((k, v) in obj) {
            if (k == "elements") continue
            updated[k] = v
        }
        val existingTables = updated["elementTables"] as? JsonArray
        updated["elementTables"] = buildJsonArray {
            existingTables?.forEach { add(it) }
            add(table)
        }
        return JsonObject(updated)
    }
}
