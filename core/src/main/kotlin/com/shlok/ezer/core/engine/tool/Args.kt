package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.tool.ToolDef
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One argument of a call is not usable. The text goes back to the model, so it says what would be. */
internal class ArgError(val field: String, what: String) : Exception("$field: $what")

/** An element of a page. */
internal val PAGE_REF_RE = Regex("@e[1-9][0-9]*")

/** A place found by eye. */
internal val LOCATED_REF = Regex("@v[1-9][0-9]*")

/**
 * The arguments of one call, checked against the tool as they are asked for. A missing one and JSON `null` are the same: null here.
 * Every other surprise is an [ArgError].
 */
internal class Args(val tool: ToolDef, val o: JsonObject) {
    init {
        o.keys.find { it !in tool.allowed }?.let { stranger ->
            val listed = tool.allowed.filterNot { it == "reason" }.joinToString()
            val unknown = Feedback.format("args.unknown", "tool" to tool.name, "allowed" to listed)
            throw ArgError(stranger, if ("ref" in tool.allowed) Feedback.format("args.unknown_ref", "unknown" to unknown) else unknown)
        }
        tool.required.find { given(it) == null }?.let { refuse(it, "required") }
    }

    /** [min] counts without the spaces around it, [max] with them. */
    fun str(k: String, min: Int = 1, max: Int = Int.MAX_VALUE): String? {
        val value = scalar(k) ?: return null
        if (!value.isString) refuse(k, "must be a string")
        return value.content.also {
            if (it.trim().length < min) refuse(k, "must not be blank")
            if (it.length > max) refuse(k, "must be at most $max characters")
        }
    }

    /** Models also write numbers as text. */
    fun number(k: String): Double? = scalar(k)?.let { finite(it) ?: refuse(k, "must be a number") }

    fun int(k: String, min: Int, max: Int): Int? {
        val n = number(k) ?: return null
        if (!n.isWhole()) refuse(k, "must be an integer")
        if (n !in min.toDouble()..max.toDouble()) refuse(k, "must be between $min and $max")
        return n.toInt()
    }

    /** A place on the screen from 0 to 999. Some models send both edges, then it is the middle. */
    fun coord(k: String): Int? {
        val edges = (o[k] as? JsonArray)?.takeIf { it.size == 2 }?.mapNotNull(::parsed)?.takeIf { it.size == 2 } ?: return int(k, 0, LAST_PLACE)
        val middle = edges.average()
        if (!middle.isFinite()) refuse(k, "must be a finite number")
        return middle.roundToInt().also { if (it !in 0..LAST_PLACE) refuse(k, "must be between 0 and $LAST_PLACE") }
    }

    fun strList(k: String, min: Int, max: Int, itemMax: Int = 200): List<String>? = list(k, min, max, "strings")?.map { e ->
        (e as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() && it.content.length <= itemMax }?.content
            ?: refuse(k, "items must be non-blank strings up to $itemMax characters")
    }

    /** Numbers of things, so from 1 on. */
    fun intList(k: String, min: Int, max: Int): List<Int>? = list(k, min, max, "integers")?.map { e ->
        (e as? JsonPrimitive)?.takeIf { !it.isString }?.let(::finite)?.takeIf { it.isWhole() && it in 1.0..Int.MAX_VALUE.toDouble() }?.toInt()
            ?: refuse(k, "items must be positive integers")
    }

    fun bool(k: String, default: Boolean): Boolean = when (scalar(k)?.content?.trim()?.lowercase()) {
        null -> default
        "true" -> true
        "false", "" -> false
        else -> refuse(k, "must be a boolean")
    }

    fun obj(k: String): JsonObject? = given(k)?.let { it as? JsonObject ?: refuse(k, "must be a JSON object") }

    fun arr(k: String): JsonArray? = given(k)?.let { it as? JsonArray ?: refuse(k, "must be a JSON array") }

    /** An element and the read it is from, which only count together. [located]: also a place found by eye. */
    fun ref(located: Boolean = false): Pair<String, String>? {
        val ref = str("ref")
        val snapshot = str("snapshotId")
        return when {
            ref == null && snapshot == null -> null
            ref == null -> refuse("ref", "required when snapshotId is given")
            snapshot == null -> refuse("snapshotId", "required when ref is given")
            PAGE_REF_RE.matches(ref) || (located && LOCATED_REF.matches(ref)) -> ref to snapshot
            LOCATED_REF.matches(ref) -> refuse("ref", "@vN from locating on screen can only be tapped or typed into; use an @eN ref from a screen read here")
            else -> refuse("ref", "must look like @e3")
        }
    }

    private fun given(k: String): JsonElement? = o[k]?.takeIf { it !is JsonNull }

    private fun scalar(k: String): JsonPrimitive? = given(k)?.let { it as? JsonPrimitive ?: refuse(k, "must be a scalar") }

    private fun list(k: String, min: Int, max: Int, of: String): JsonArray? = given(k)?.let {
        val all = it as? JsonArray ?: refuse(k, "must be an array of $of")
        if (all.size !in min..max) refuse(k, "must have $min-$max items")
        all
    }

    private fun refuse(k: String, what: String): Nothing = throw ArgError(k, what)

    private companion object {
        const val LAST_PLACE = 999

        fun parsed(e: JsonElement): Double? = (e as? JsonPrimitive)?.content?.trim()?.toDoubleOrNull()

        fun finite(e: JsonElement): Double? = parsed(e)?.takeIf { it.isFinite() }

        fun Double.isWhole() = this % 1.0 == 0.0
    }
}
