package com.shlok.ezer.core.engine.tool

import java.net.URLDecoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Makes the schema of a plugin or a connected server safe for every model service: no references, no choices, no words they refuse.
 * The result only guides the model, whoever runs the tool checks the arguments again. So where several shapes are possible it allows more, never less.
 */
object SchemaCleaner {
    class Fields(val fields: Map<String, JsonObject>, val required: List<String>)

    fun fields(schema: JsonObject): Fields {
        val clean = Pass(schema).clean(schema, 0, emptySet())
        val props = clean.objectAt(PROPERTIES)?.mapValues { it.value as? JsonObject ?: ANYTHING }.orEmpty()
        val required = clean.names(REQUIRED)
        return Fields(props + required.filter { it !in props }.associateWith { ANYTHING }, required)
    }

    private class Pass(private val root: JsonObject) {
        /** Schemas can name themselves many times over, which grows without end long before the depth does. */
        private var left = MOST_NODES

        fun clean(given: JsonObject, depth: Int, following: Set<String>): JsonObject {
            if (depth > 0 && given.isEmpty()) return ANYTHING
            if (--left < 0) return brief(given)
            given.textAt(REF)?.let { ref ->
                val target = if (ref in following) null else local(ref)
                val meant = when {
                    target == null -> TEXT
                    depth >= MOST_DEPTH -> brief(target)
                    else -> clean(target, depth + 1, following + ref)
                }
                val beside = JsonObject(given - REF)
                return if (beside.isEmpty()) meant else tidy(both(meant, if (depth >= MOST_DEPTH) JsonObject(beside.filterKeys { it in SAID }) else clean(beside, depth + 1, following + ref)), depth)
            }
            if (depth >= MOST_DEPTH) return brief(given)
            fun parts(key: String) = given.listAt(key).orEmpty().filterIsInstance<JsonObject>().filterNot(::isNull).map { clean(it, depth + 1, following) }
            val together = parts("allOf").reduceOrNull { all, next -> both(all, next, firstStands = true) }
            val base = (listOf(together) + CHOICES.map { parts(it).takeIf { all -> all.isNotEmpty() }?.let(::either) }).filterNotNull()
                .reduceOrNull { all, next -> both(all, next, firstStands = true) }
            val own = own(given, depth, following)
            return tidy(if (base == null) own else both(base, own), depth)
        }

        /** Only addresses inside the same schema. Nothing is fetched. */
        private fun local(ref: String): JsonObject? {
            if (ref == "#") return root
            if (!ref.startsWith("#/")) return null
            var at: JsonElement? = root
            for (step in ref.drop(2).split('/')) {
                val name = plain(step).replace("~1", "/").replace("~0", "~")
                at = when (val here = at) {
                    is JsonObject -> here[name]
                    is JsonArray -> name.toIntOrNull()?.let(here::getOrNull)
                    else -> null
                }
            }
            return at as? JsonObject
        }

        private fun plain(step: String): String =
            if ('%' !in step) step else try { URLDecoder.decode(step.replace("+", "%2B"), "UTF-8") } catch (_: IllegalArgumentException) { step }

        private fun own(s: JsonObject, depth: Int, following: Set<String>): JsonObject {
            val out = LinkedHashMap<String, JsonElement>()
            for (k in KEPT) s[k]?.takeIf { it !is JsonNull }?.let { out[k] = it }
            (s[EXTRA] as? JsonPrimitive)?.takeIf { it.booleanOrNull != null }?.let { out[EXTRA] = it }
            val values = s.listAt(ENUM) ?: s["const"]?.let(::listOf)
            values?.filter { it !is JsonNull }?.distinct()?.takeIf { it.isNotEmpty() }?.let { out[ENUM] = JsonArray(it) }
            val props = s.objectAt(PROPERTIES)?.mapValues { (_, v) -> (v as? JsonObject)?.let { clean(it, depth + 1, following) } ?: ANYTHING }
            if (props != null) out[PROPERTIES] = JsonObject(props)
            out += required(s.names(REQUIRED))
            val type = typeOf(s) ?: if (props != null) OBJECT else if (ITEMS in s) ARRAY else values?.let(::typeOfAll)
            if (type != null) out[TYPE] = JsonPrimitive(type)
            if (type == ARRAY) {
                // A list with a kind for each place gets the first one: the services know only one kind for all.
                val item = when (val i = s[ITEMS]) { is JsonArray -> i.firstOrNull(); else -> i } as? JsonObject
                out[ITEMS] = item?.let { clean(it, depth + 1, following) }?.takeIf { it.isNotEmpty() } ?: TEXT
            }
            return JsonObject(out)
        }
    }

    /** What a schema is, without what is in it. */
    private fun brief(s: JsonObject): JsonObject {
        val type = typeOf(s) ?: if (PROPERTIES in s) OBJECT else if (ITEMS in s) ARRAY else "string"
        return JsonObject(listOfNotNull(TYPE to JsonPrimitive(type), if (type == ARRAY) ITEMS to TEXT else null, s.said()?.let { DESCRIPTION to JsonPrimitive(it) }).toMap())
    }

    /** Fields belong to objects, and only a field that exists can be required. At the top a missing one is added later, so that the tool can be called. */
    private fun tidy(given: JsonObject, depth: Int): JsonObject {
        val type = given.textAt(TYPE)
        val s = if (type == null || type == ARRAY) given else JsonObject(given - ITEMS)
        if (type != null && type != OBJECT) return JsonObject(s - PROPERTIES - REQUIRED)
        val props = s.objectAt(PROPERTIES) ?: return s
        if (depth == 0) return s
        val out = s - REQUIRED + required(s.names(REQUIRED).filter { it in props })
        return JsonObject(if (props.isEmpty()) out - PROPERTIES else out)
    }

    /** A list of types keeps its first real one. */
    private fun typeOf(s: JsonObject): String? =
        (s.textAt(TYPE)?.let(::listOf) ?: s.names(TYPE)).firstOrNull { it != "null" && it.isNotBlank() }

    private fun typeOfAll(values: List<JsonElement>): String? = values.filter { it !is JsonNull }.map(::typeOfValue).distinct().singleOrNull()

    private fun typeOfValue(e: JsonElement): String = when (e) {
        is JsonObject -> OBJECT
        is JsonArray -> ARRAY
        is JsonPrimitive -> if (e.isString) "string" else if (e.booleanOrNull != null) "boolean" else if (e.longOrNull != null) "integer" else "number"
    }

    private fun isNull(s: JsonObject): Boolean =
        s.textAt(TYPE) == "null" || s.names(TYPE).let { it.isNotEmpty() && it.all { t -> t == "null" } } || s["const"] is JsonNull

    /** Both count: all fields, all required ones. Where they differ the second one stands, or the first with [firstStands]. */
    private fun both(a: JsonObject, b: JsonObject, firstStands: Boolean = false): JsonObject {
        val out = LinkedHashMap<String, JsonElement>(a)
        for ((k, v) in b) if (k !in a || (!firstStands && !(k == DESCRIPTION && b.said() == null))) out[k] = v
        val x = a.objectAt(PROPERTIES)
        val y = b.objectAt(PROPERTIES)
        if (x != null && y != null) out[PROPERTIES] = JsonObject(x + y.mapValues { (k, v) -> x[k]?.let { both(it as JsonObject, v as JsonObject, firstStands) } ?: v })
        if (x != null || y != null) out[TYPE] = JsonPrimitive(OBJECT)
        return JsonObject(out + required(a.names(REQUIRED) + b.names(REQUIRED)))
    }

    /** One of [all]: every field any of them has, but only what each of them needs is needed. */
    private fun either(all: List<JsonObject>): JsonObject {
        val first = all.first()
        if (all.size == 1) return first
        val said = all.firstNotNullOfOrNull { it.said() }?.let { mapOf(DESCRIPTION to JsonPrimitive(it)) }.orEmpty()
        val types = all.mapNotNull { it.textAt(TYPE) }.distinct()
        val objects = all.all { it.textAt(TYPE) == OBJECT || PROPERTIES in it || REQUIRED in it }
        if (types.size > 1 && !objects) {
            val hint = "Accepts: ${types.joinToString(" | ")}"
            return JsonObject(first + (DESCRIPTION to JsonPrimitive(first.said()?.let { "$it ($hint)" } ?: hint)))
        }
        // A limit that only some of them have would refuse what the others take.
        val same = first.filter { (k, v) -> k !in SAID && all.all { it[k] == v } }
        val out = LinkedHashMap<String, JsonElement>(same + said)
        if (types.isNotEmpty()) out[TYPE] = JsonPrimitive(types.first())
        if (all.all { ENUM in it }) out[ENUM] = JsonArray(all.flatMap { it.listAt(ENUM).orEmpty() }.distinct())
        if (out[TYPE] == JsonPrimitive(ARRAY)) out[ITEMS] = either(all.mapNotNull { it.objectAt(ITEMS) }.distinct().ifEmpty { listOf(TEXT) })
        if (objects) {
            out[TYPE] = JsonPrimitive(OBJECT)
            val props = all.mapNotNull { it.objectAt(PROPERTIES) }
            val names = props.flatMap { it.keys }.distinct()
            if (names.isNotEmpty()) out[PROPERTIES] = JsonObject(names.associateWith { n -> either(props.mapNotNull { it.objectAt(n) }.distinct()) })
            // What one of them forbids another may name, so nothing is forbidden.
            out -= setOf(REQUIRED, EXTRA)
            out += required(all.map { it.names(REQUIRED) }.reduce { x, y -> x.filter(y::contains) })
        }
        return JsonObject(out)
    }

    private fun required(names: Collection<String>): Map<String, JsonElement> =
        if (names.isEmpty()) emptyMap() else mapOf(REQUIRED to JsonArray(names.distinct().map(::JsonPrimitive)))

    private fun JsonObject.said(): String? = textAt(DESCRIPTION)?.takeIf { it.isNotBlank() }
    private fun JsonObject.objectAt(key: String) = this[key] as? JsonObject
    private fun JsonObject.listAt(key: String): List<JsonElement>? = this[key] as? JsonArray
    private fun JsonObject.names(key: String): List<String> =
        listAt(key)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString && p.content.isNotBlank() }?.content }?.distinct().orEmpty()

    private const val REF = "\$ref"
    private const val TYPE = "type"
    private const val ENUM = "enum"
    private const val ITEMS = "items"
    private const val PROPERTIES = "properties"
    private const val REQUIRED = "required"
    private const val DESCRIPTION = "description"
    private const val EXTRA = "additionalProperties"
    private const val OBJECT = "object"
    private const val ARRAY = "array"
    private const val MOST_DEPTH = 8
    private const val MOST_NODES = 2_000
    private val CHOICES = listOf("anyOf", "oneOf")
    private val SAID = setOf(DESCRIPTION, "default")
    private val ANYTHING = JsonObject(emptyMap())
    private val TEXT = JsonObject(mapOf(TYPE to JsonPrimitive("string")))
    private val KEPT = listOf("title", DESCRIPTION, "format", "pattern", "minLength", "maxLength", "default", "minimum", "maximum",
        "exclusiveMinimum", "exclusiveMaximum", "multipleOf", "minItems", "maxItems", "uniqueItems", "minProperties", "maxProperties")
}
