package com.shlok.ezer.core.engine.mcpclient

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLDecoder

/**
 * Whether a schema stays small once its references are filled in. A few lines that point at each other can unfold into
 * millions of parts, so this walks the same way as `ToolSchema`, but stops when it is too much.
 */
internal class SchemaSize(private val root: JsonObject) {
    private var left = MAX_PARTS

    fun tooLarge(): Boolean {
        walk(root, emptySet(), 0)
        return left < 0
    }

    private fun walk(part: JsonElement?, filledIn: Set<String>, depth: Int) {
        if (part !is JsonObject || --left < 0 || depth > DEPTH) return
        val ref = (part["\$ref"] as? JsonPrimitive)?.content
        if (ref != null && ref !in filledIn) walk(target(ref), filledIn + ref, depth + 1)
        for ((key, value) in part) {
            when (key) {
                "properties" -> (value as? JsonObject)?.values?.forEach { walk(it, filledIn, depth + 1) }
                "items", "allOf", "anyOf", "oneOf" ->
                    if (value is JsonArray) value.forEach { walk(it, filledIn, depth + 1) } else walk(value, filledIn, depth + 1)
            }
            if (left < 0) return
        }
    }

    private fun target(ref: String): JsonElement? {
        if (!ref.startsWith("#/")) return null
        return ref.drop(2).split('/').fold(root as JsonElement?) { at, step ->
            val key = plain(step)
            if (at is JsonArray) key.toIntOrNull()?.let(at::getOrNull) else (at as? JsonObject)?.get(key)
        }
    }

    private fun plain(step: String): String {
        val text = if ('%' in step) runCatching { URLDecoder.decode(step.replace("+", "%2B"), "UTF-8") }.getOrDefault(step) else step
        return text.replace("~1", "/").replace("~0", "~")
    }

    private companion object {
        /** As deep as `ToolSchema` goes. */
        const val DEPTH = 8
        const val MAX_PARTS = 50_000
    }
}
