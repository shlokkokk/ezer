package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.screen.observation.ObsKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

object LegacyEvents {
    fun upgrade(element: JsonElement): JsonElement {
        if (element !is JsonObject) return element
        val type = (element["type"] as? JsonPrimitive)?.contentOrNull ?: return element
        return when (type) {
            "screen_text" -> upgradeScreenText(element)
            "screen_saved" -> upgradeScreenSaved(element)
            else -> element
        }
    }

    private fun upgradeScreenText(obj: JsonObject): JsonObject = buildJsonObject {
        put("type", "observed")
        obj["atMs"]?.let { put("atMs", it) }
        obj["step"]?.let { put("step", it) }
        put("kind", ObsKind.Read.wire)
        val site = (obj["site"] as? JsonPrimitive)?.contentOrNull
        val app = (obj["app"] as? JsonPrimitive)?.contentOrNull
        when {
            !site.isNullOrEmpty() -> {
                put("source", "web")
                put("place", buildJsonObject {
                    put("kind", "site")
                    put("name", site)
                })
            }
            !app.isNullOrEmpty() -> {
                put("source", "phone")
                put("place", buildJsonObject {
                    put("kind", "app")
                    put("name", app)
                })
            }
        }
        val names = (obj["names"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?.joinToString("\n")
            .orEmpty()
        put("text", names)
        obj["inputs"]?.let { put("inputs", it) }
        obj["focused"]?.let { put("focused", it) }
    }

    private fun upgradeScreenSaved(obj: JsonObject): JsonObject = buildJsonObject {
        put("type", "media")
        obj["atMs"]?.let { put("atMs", it) }
        obj["step"]?.let { put("step", it) }
        obj["screenshotId"]?.let { put("mediaId", it) }
        obj["app"]?.let { put("place", it) }
    }
}
