package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.scalar
import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Usage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

/** A token count. Some gateways write 12.0, and a broken one must not break the reply. */
internal fun JsonObject.count(key: String): Int? = scalar(key)?.toDoubleOrNull()?.takeIf { it >= 0 }?.toInt()

/** Arguments as the model wrote them. Some services send an object instead of its text. */
internal fun argumentsOf(given: JsonElement?): String = when (given) {
    null, JsonNull -> ""
    is JsonPrimitive -> given.content
    else -> given.toString()
}

/** A call as it is given out. A service that forgets the id or the name gives nothing that could be run or answered,
 * unless [withoutId] says how a new id starts. */
internal fun CallIds.call(id: String?, name: String?, arguments: String, inStream: Boolean, opaque: String? = null, withoutId: String? = null): Part.ToolCall {
    if ((id.isNullOrEmpty() && withoutId == null) || name.isNullOrEmpty()) throw ModelError.BadResponse("A tool call has no name or id", inStream = inStream)
    return Part.ToolCall(if (id.isNullOrEmpty()) new(withoutId!!) else own(id), name, arguments.ifBlank { "{}" }, opaque)
}

/** [input] counts everything that was read, also from the cache. Null when the service did not say how much. */
internal fun usageOf(input: Int?, output: Int?, cached: Int?, reasoning: Int?): Usage? {
    if (input == null) return null
    val all = output ?: 0
    return Usage(input, all, (cached ?: 0).coerceAtMost(input), (reasoning ?: 0).coerceAtMost(all), cached != null)
}

/** The text parts of a content list. */
internal fun textOf(blocks: List<JsonObject>, vararg types: String): String = blocks.filter { it.str("type") in types }.joinToString("") { it.str("text").orEmpty() }
