package com.shlok.ezer.core.engine.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The value when it is a JSON string. */
internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** A string, number or boolean as text. */
internal fun JsonObject.scalar(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

/** Null for broken JSON and for anything but an object. */
internal fun Json.jsonObjectOrNull(text: String): JsonObject? = try {
    parseToJsonElement(text) as? JsonObject
} catch (e: IllegalArgumentException) {
    null
} catch (e: StackOverflowError) {
    null
}
