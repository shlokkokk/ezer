package com.shlok.ezer.core.engine.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Gemini knows only a small part of JSON Schema and refuses the whole request for one word it does not know. */
internal object GeminiSchema {
    private val UNKNOWN = setOf(
        "additionalProperties", "\$schema", "\$id", "\$defs", "definitions", "\$ref", "allOf", "not", "const", "examples", "\$comment", "\$vocabulary", "\$anchor",
        "\$dynamicRef", "\$dynamicAnchor", "dependentSchemas", "dependentRequired", "dependencies", "patternProperties", "propertyNames", "if", "then", "else",
        "unevaluatedProperties", "unevaluatedItems", "exclusiveMinimum", "exclusiveMaximum", "multipleOf", "contentEncoding", "contentMediaType", "readOnly",
        "writeOnly", "deprecated",
    )
    private val TEXT = JsonObject(mapOf("type" to JsonPrimitive("string")))

    /** Null for a tool without any parameter. */
    fun parameters(schema: JsonElement): JsonObject? = clean(schema).takeIf { !(it["properties"] as? JsonObject).isNullOrEmpty() }

    private fun nested(schema: JsonElement): JsonObject = clean(schema).takeIf { it.isNotEmpty() } ?: TEXT

    private fun clean(schema: JsonElement): JsonObject {
        if (schema !is JsonObject) return JsonObject(emptyMap())
        val out = LinkedHashMap<String, JsonElement>()
        for ((key, value) in schema) when (key) {
            in UNKNOWN, "type", "enum", "items", "properties", "required", "anyOf", "oneOf" -> Unit
            else -> out[key] = value
        }
        type(schema, out)
        schema["const"]?.let { constant(it, out) }
        (schema["enum"] as? JsonArray)?.filter { it is JsonPrimitive && it.isString }?.takeIf { it.isNotEmpty() }?.let { out["enum"] = JsonArray(it) }
        for (key in listOf("anyOf", "oneOf")) (schema[key] as? JsonArray)?.let { choice(it, out) }
        items(schema["items"], out)
        properties(schema, out)
        return JsonObject(out)
    }

    private fun type(schema: JsonObject, out: MutableMap<String, JsonElement>) {
        val names = when (val type = schema["type"]) {
            is JsonArray -> type.filterIsInstance<JsonPrimitive>().map { it.content }
            is JsonPrimitive -> listOf(type.content)
            else -> return
        }
        val name = names.firstOrNull { it != "null" }
        out["type"] = JsonPrimitive(name ?: "string")
        if ("null" in names) out["nullable"] = JsonPrimitive(true)
    }

    private fun constant(value: JsonElement, out: MutableMap<String, JsonElement>) {
        if (value is JsonPrimitive && value.isString) out["enum"] = JsonArray(listOf(value))
        val type = when {
            value is JsonNull -> null
            value is JsonObject -> "object"
            value is JsonArray -> "array"
            value is JsonPrimitive && value.isString -> "string"
            value.toString() == "true" || value.toString() == "false" -> "boolean"
            value.toString().toLongOrNull() != null -> "integer"
            else -> "number"
        }
        if (type == null) out["nullable"] = JsonPrimitive(true)
        out.putIfAbsent("type", JsonPrimitive(type ?: "string"))
    }

    /** What stands beside the choice counts more than what a branch says. */
    private fun choice(branches: JsonArray, out: MutableMap<String, JsonElement>) {
        val real = branches.filterNot { it is JsonObject && (it["type"] as? JsonPrimitive)?.content == "null" }
        if (real.size < branches.size) out["nullable"] = JsonPrimitive(true)
        if (real.size == 1) clean(real.single()).forEach { (key, value) -> out.putIfAbsent(key, value) }
        else if (real.isNotEmpty()) out["anyOf"] = JsonArray(real.map(::nested))
    }

    private fun items(given: JsonElement?, out: MutableMap<String, JsonElement>) {
        val item = if (given is JsonArray) given.firstOrNull() else given
        if (item != null) out.putIfAbsent("type", JsonPrimitive("array"))
        if (text(out["type"]) != "array") return
        if (item != null) out["items"] = nested(item) else out.putIfAbsent("items", TEXT)
    }

    private fun properties(schema: JsonObject, out: MutableMap<String, JsonElement>) {
        val given = schema["properties"] as? JsonObject
        if (given != null) out.putIfAbsent("type", JsonPrimitive("object"))
        if (text(out["type"]) != "object") {
            out -= listOf("properties", "required")
            return
        }
        if (given.isNullOrEmpty()) return
        val properties = given.mapValues { nested(it.value) }
        out["properties"] = JsonObject(properties)
        (schema["required"] as? JsonArray)?.filter { text(it) in properties }?.takeIf { it.isNotEmpty() }?.let { out["required"] = JsonArray(it) }
    }

    private fun text(value: JsonElement?): String? = (value as? JsonPrimitive)?.content
}
