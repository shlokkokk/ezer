package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.PlaceKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Lines that older versions wrote into the record of a task, in the shape of today. */
internal object FormerEvents {
    fun upgrade(line: JsonElement): JsonElement {
        if (line !is JsonObject) return line
        return when (line.word("type")) {
            "screen_text" -> read(line)
            "screen_saved" -> renamed(line, "media", mapOf("atMs" to "atMs", "screenshotId" to "mediaId", "step" to "step", "app" to "place"))
            else -> line
        }
    }

    /** What was seen in an app or on a site. A site counted more when both were written down. */
    private fun read(line: JsonObject): JsonObject {
        val site = line.word("site")
        val place = site ?: line.word("app")
        return buildJsonObject {
            for ((name, value) in renamed(line, "observed", mapOf("atMs" to "atMs", "step" to "step"))) put(name, value)
            put("kind", ObsKind.Read.wire)
            if (place != null) {
                put("place", buildJsonObject {
                    put("kind", (if (site != null) PlaceKind.Site else PlaceKind.App).wire)
                    put("name", place)
                })
                put("source", if (site != null) "web" else "phone")
            }
            put("text", (line["names"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString("\n"))
            for (name in listOf("inputs", "focused")) line[name]?.let { put(name, it) }
        }
    }

    private fun renamed(line: JsonObject, type: String, names: Map<String, String>) = buildJsonObject {
        put("type", type)
        for ((old, new) in names) line[old]?.let { put(new, it) }
    }

    private fun JsonObject.word(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
}
