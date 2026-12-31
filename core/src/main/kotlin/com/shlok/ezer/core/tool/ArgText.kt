package com.shlok.ezer.core.tool

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The text under [k], null when it is missing or something else. */
internal fun JsonObject.argStr(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
