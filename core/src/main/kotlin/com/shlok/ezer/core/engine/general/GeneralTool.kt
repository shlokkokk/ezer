package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.ArgProblem
import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.ToolSheet
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** A tool every task has, whatever the phone can do. What it does and leaves behind is said here and nowhere else. */
abstract class GeneralTool(
    final override val name: String, final override val verb: Verb, final override val risk: Risk, final override val leaves: Leaves,
    final override val label: String?, final override val offScreen: Boolean = false,
) : EngineTool {
    protected fun sheet(vararg fields: Pair<String, JsonObject>, required: List<String> = emptyList(), about: String = Prompts.tool(name)) =
        ToolSheet(about, linkedMapOf(*fields), required)
}

internal fun textField(words: String, options: List<String>? = null, max: Int? = null): JsonObject = buildJsonObject {
    put("type", "string"); put("description", words)
    options?.let { put("enum", JsonArray(it.map(::JsonPrimitive))) }
    max?.let { put("minLength", 1); put("maxLength", it) }
}

internal fun wholeField(words: String, min: Int? = null, max: Int? = null): JsonObject = buildJsonObject {
    put("type", "integer"); put("description", words)
    min?.let { put("minimum", it) }
    max?.let { put("maximum", it) }
}

internal fun flagField(words: String): JsonObject = buildJsonObject { put("type", "boolean"); put("description", words) }

internal fun textsField(words: String, min: Int? = null, max: Int? = null): JsonObject = buildJsonObject {
    put("type", "array"); put("description", words)
    min?.let { put("minItems", it) }
    max?.let { put("maxItems", it) }
    putJsonObject("items") { put("type", "string") }
}

internal fun answer(words: JsonObjectBuilder.() -> Unit): ToolExecution = ToolExecution(buildJsonObject { put("ok", true); words() })

/** One of [options], or another word for one of them. */
internal fun ToolArgs.choice(name: String, options: List<String>, also: Map<String, String> = emptyMap()): String? {
    val given = text(name)?.trim() ?: return null
    return (also[given] ?: given).takeIf { it in options } ?: throw ArgProblem(name, "must be one of ${options.joinToString("|")}")
}

/** Texts without blanks around them. */
internal fun ToolArgs.texts(name: String, count: IntRange, each: Int): List<String>? {
    val list = (given(name) ?: return null) as? JsonArray ?: throw ArgProblem(name, "must be an array of strings")
    if (list.size !in count) throw ArgProblem(name, if (count.first == 0) "must have at most ${count.last} items" else "must have ${count.first}-${count.last} items")
    return list.map { e ->
        (e as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() && it.length <= each }
            ?: throw ArgProblem(name, "items must be non-blank strings up to $each characters")
    }
}

internal fun required(name: String): Nothing = throw ArgProblem(name, "required")

/** At most [max] characters. An emoji is never cut in two, and the reader can see that something is missing. */
internal fun String.short(max: Int): String = trim().let { if (it.length <= max) it else it.takeWhole(max - 1) + "…" }
