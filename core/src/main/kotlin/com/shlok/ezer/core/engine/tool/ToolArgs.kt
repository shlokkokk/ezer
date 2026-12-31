package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.engine.prompt.Feedback
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class ArgProblem(val field: String, val what: String) : Exception("$field: $what")

/** The arguments of one call, checked against its sheet. Every reader gives the value, null when it is missing, or an [ArgProblem]. */
class ToolArgs(tool: String, sheet: ToolSheet, val fields: JsonObject) {
    init {
        val known = sheet.fields.keys + ToolSheet.REASON
        fields.keys.firstOrNull { it !in known }?.let { stranger ->
            val unknown = Feedback.format("args.unknown", "tool" to tool, "allowed" to sheet.fields.keys.joinToString())
            throw ArgProblem(stranger, if ("ref" in sheet.fields) Feedback.format("args.unknown_ref", "unknown" to unknown) else unknown)
        }
        sheet.required.firstOrNull { given(it) == null }?.let { throw ArgProblem(it, "required") }
    }

    /** JSON null counts as missing. */
    fun given(name: String): JsonElement? = fields[name]?.takeIf { it !is JsonNull }

    fun text(name: String, min: Int = 1, max: Int = Int.MAX_VALUE): String? {
        val p = given(name) ?: return null
        if (p !is JsonPrimitive || !p.isString) throw ArgProblem(name, "must be a string")
        val s = p.content
        if (s.isBlank()) throw ArgProblem(name, "must not be blank")
        if (s.length < min) throw ArgProblem(name, "must have at least $min characters")
        if (s.length > max) throw ArgProblem(name, "must have at most $max characters")
        return s
    }

    /** A number may also come as text. */
    fun number(name: String, range: ClosedFloatingPointRange<Double>? = null): Double? {
        val p = given(name) ?: return null
        val n = finite(p) ?: throw ArgProblem(name, "must be a number")
        if (range != null && n !in range) throw ArgProblem(name, "must be ${plain(range.start)}-${plain(range.endInclusive)}")
        return n
    }

    fun whole(name: String, min: Int, max: Int): Int? {
        val n = number(name) ?: return null
        if (n % 1.0 != 0.0) throw ArgProblem(name, "must be a whole number")
        if (n < min || n > max) throw ArgProblem(name, "must be $min-$max")
        return n.toInt()
    }

    fun flag(name: String): Boolean? = when (val p = given(name)) {
        null -> null
        is JsonPrimitive -> when (p.content.trim().lowercase()) {
            "true" -> true
            "false", "" -> false
            else -> throw ArgProblem(name, "must be true or false")
        }
        else -> throw ArgProblem(name, "must be true or false")
    }

    /** A place on the screen, 0 to 999. A pair counts as its middle. */
    fun place(name: String): Int? {
        val e = given(name) ?: return null
        val n = if (e is JsonArray) {
            val pair = e.map { finite(it) }
            if (pair.size != 2 || null in pair) throw ArgProblem(name, "must be a number 0-999")
            pair.filterNotNull().average()
        } else finite(e) ?: throw ArgProblem(name, "must be a number 0-999")
        if (n < 0 || n > 999) throw ArgProblem(name, "must be 0-999")
        return Math.round(n).toInt()
    }

    /** `ref` and `snapshotId`, which belong together. [sight] allows the marks of elements found by eye. */
    fun element(sight: Boolean = false): Pair<String, String>? {
        val ref = text("ref")
        val shot = text("snapshotId")
        if (ref == null && shot == null) return null
        if (ref == null) throw ArgProblem("ref", "required with snapshotId")
        if (shot == null) throw ArgProblem("snapshotId", "required with ref")
        if (!(if (sight) ANY_REF else LISTED_REF).matches(ref)) throw ArgProblem("ref", "must be a ref from the element list, like @e3")
        return ref to shot
    }

    companion object {
        private val LISTED_REF = Regex("@e\\d+")
        private val ANY_REF = Regex("@[ev]\\d+")

        private fun finite(e: JsonElement): Double? = (e as? JsonPrimitive)?.content?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }
        private fun plain(d: Double) = if (d % 1.0 == 0.0) d.toLong().toString() else d.toString()

        /** Empty text is a call without arguments. */
        fun parse(json: String): JsonObject {
            if (json.isBlank()) return NONE
            val e = try { Json.parseToJsonElement(json) } catch (e: SerializationException) { throw ArgProblem("arguments", "not valid JSON") }
            return e as? JsonObject ?: throw ArgProblem("arguments", "must be a JSON object")
        }

        /** For a decision before the call runs: what cannot be read is empty here, and refused by the tool itself. */
        fun parseOrNone(json: String): JsonObject = try { parse(json) } catch (e: ArgProblem) { NONE }

        private val NONE = JsonObject(emptyMap())
    }
}
