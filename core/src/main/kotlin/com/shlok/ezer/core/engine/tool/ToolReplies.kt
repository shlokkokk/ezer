package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The error answers of tools, always in the same layout. */
internal fun failed(code: String, message: String, recoverable: Boolean = true, more: Map<String, JsonElement> = emptyMap()): ToolExecution =
    ToolExecution(buildJsonObject {
        put("ok", false); put("error", code); put("message", message); put("recoverable", recoverable)
        more.forEach { (k, v) -> put(k, v) }
    })

/** The text of a field that is a JSON string. A number is no text. */
internal fun JsonObject.textAt(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.flagAt(key: String): Boolean? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull

internal val ToolExecution.worked: Boolean get() = content.flagAt("ok") == true
internal val ToolExecution.error: String? get() = content.textAt("error")
