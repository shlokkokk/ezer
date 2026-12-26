package com.shlok.ezer.core.engine.tool

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Makes the schema of a plugin or a connected server safe for every model service. The result only guides the model: whoever runs the tool
 * checks the arguments again. So where several shapes are possible, the result allows more, never less.
 */
object SchemaCleaner {
    class Fields(val fields: Map<String, JsonObject>, val required: List<String>)

    fun fields(schema: JsonObject): Fields {
        val clean = Pass(schema).clean(schema, 0, emptySet())
        val props = clean.objectAt("properties")?.mapValues { it.value as? JsonObject ?: ANYTHING }.orEmpty()
        val required = clean.names("required")
        return Fields(props + required.filter { it !in props }.associateWith { ANYTHING }, required)
    }

    private class Pass(private val root: JsonObject) {
        /** Schemas can name themselves many times over, which grows without end long before the depth does. */
        private var left = MOST_NODES

        fun clean(e: JsonElement?, depth: Int, following: Set<String>): JsonObject {
            if (depth > MOST_DEPTH || --left < 0) return TEXT
            val given = e as? JsonObject ?: return ANYTHING
            given.textAt(REF)?.let { ref ->
                val target = if (ref in following) null else local(ref)
                return if (target == null) TEXT else clean(JsonObject(target + (given - REF)), depth + 1, following + ref)
            }
            var out = own(given, depth, following)
            given.listAt("allOf")?.forEach { out = both(out, clean(it, depth + 1, following)) }
            for (key in CHOICES) given.listAt(key)?.let { all ->
                val kinds = all.filterNot(::isNull).map { clean(it, depth + 1, following) }
                if (kinds.isNotEmpty()) out = both(kinds.reduce(::either), out)
            }
            return out
        }

        /** Only addresses inside the same schema. Nothing is fetched. */
        private fun local(ref: String): JsonObject? {
            if (ref == "#") return root
            if (!ref.startsWith("#/")) return null
            var at: JsonElement = root
            for (step in ref.drop(2).split('/')) at = (at as? JsonObject)?.get(step.replace("~1", "/").replace("~0", "~")) ?: return null
            return at as? JsonObject
        }

        private fun own(s: JsonObject, depth: Int, following: Set<String>): JsonObject {
            val out = LinkedHashMap<String, JsonElement>()
            KEPT.forEach { k -> s[k]?.takeIf { it !is JsonNull }?.let { out[k] = it } }
            val options = s["const"]?.let { listOf(it) } ?: s.listAt("enum")
            options?.filter { it !is JsonNull }?.distinct()?.takeIf { it.isNotEmpty() }?.let { out["enum"] = JsonArray(it) }
            val props = s.objectAt("properties")?.mapValues { clean(it.value, depth + 1, following) }
            props?.let { out["properties"] = JsonObject(it) }
            s.names("required").takeIf { it.isNotEmpty() }?.let { r -> out["required"] = JsonArray(r.map(::JsonPrimitive)) }
            val type = typeOf(s) ?: (if (props != null) "object" else null) ?: (out["enum"] as? JsonArray)?.let(::typeOfAll)
            type?.let { out["type"] = JsonPrimitive(it) }
            if (type == "array") out["items"] = clean(s["items"] ?: TEXT, depth + 1, following).ifEmpty { TEXT }.let(::JsonObject)
            return JsonObject(out)
        }
    }

    /** A list of types keeps its first real one. */
    private fun typeOf(s: JsonObject): String? =
        s.textAt("type")?.takeIf { it != "null" } ?: s.listAt("type")?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }?.firstOrNull { it != "null" }

    private fun typeOfAll(values: JsonArray): String? = values.map(::typeOfValue).distinct().singleOrNull()

    private fun typeOfValue(e: JsonElement): String? = when {
        e is JsonObject -> "object"
        e is JsonArray -> "array"
        e !is JsonPrimitive -> null
        e.isString -> "string"
        e.booleanOrNull != null -> "boolean"
        e.longOrNull != null -> "integer"
        else -> "number"
    }

    private fun isNull(e: JsonElement) = (e as? JsonObject)?.textAt("type") == "null"

    /** Both count: all fields, all required ones. What [b] says stands. */
    private fun both(a: JsonObject, b: JsonObject): JsonObject = JsonObject(a + b + merged(a, b) + required(a.names("required") + b.names("required")))

    /** One of the two: all fields, but required is only what both require. */
    private fun either(a: JsonObject, b: JsonObject): JsonObject {
        val first = a.textAt("type")
        val second = b.textAt("type")
        if (first != second) {
            val said = (a.textAt("description")?.takeIf { it.startsWith(ACCEPTS) }?.removePrefix(ACCEPTS) ?: first ?: "any") + " | " + (second ?: "any")
            return JsonObject(TEXT + ("description" to JsonPrimitive(ACCEPTS + said)))
        }
        val options = a.listAt("enum")?.let { x -> b.listAt("enum")?.let { y -> JsonArray((x + y).distinct()) } }
        return JsonObject((b + a - "enum" - "required") + merged(a, b) + listOfNotNull(options?.let { "enum" to it }) +
            required(a.names("required").intersect(b.names("required").toSet())))
    }

    private fun merged(a: JsonObject, b: JsonObject): Map<String, JsonElement> {
        val x = a.objectAt("properties")
        val y = b.objectAt("properties")
        return if (x == null && y == null) emptyMap() else mapOf("properties" to JsonObject(x.orEmpty() + y.orEmpty()))
    }

    private fun required(names: Collection<String>): Map<String, JsonElement> =
        if (names.isEmpty()) emptyMap() else mapOf("required" to JsonArray(names.distinct().map(::JsonPrimitive)))

    private fun JsonObject.objectAt(key: String) = this[key] as? JsonObject
    private fun JsonObject.listAt(key: String): List<JsonElement>? = this[key] as? JsonArray
    private fun JsonObject.names(key: String): List<String> =
        listAt(key)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }?.distinct().orEmpty()

    private const val REF = "\$ref"
    private const val ACCEPTS = "Accepts: "
    private const val MOST_DEPTH = 8
    private const val MOST_NODES = 2_000
    private val CHOICES = listOf("anyOf", "oneOf")
    private val ANYTHING = JsonObject(emptyMap())
    private val TEXT = JsonObject(mapOf("type" to JsonPrimitive("string")))
    private val KEPT = listOf("title", "description", "format", "pattern", "minLength", "maxLength", "default", "minimum", "maximum",
        "exclusiveMinimum", "exclusiveMaximum", "multipleOf", "minItems", "maxItems", "uniqueItems")
}
