package com.shlok.ezer.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

internal object ToolArgs {
    
    fun obj(argsJson: String): JsonObject =
        runCatching { Json.parseToJsonElement(argsJson).jsonObject }.getOrDefault(JsonObject(emptyMap()))

    
    fun wire(argsJson: String): String =
        if (runCatching { Json.parseToJsonElement(argsJson).jsonObject }.isSuccess) argsJson else "{}"
}
