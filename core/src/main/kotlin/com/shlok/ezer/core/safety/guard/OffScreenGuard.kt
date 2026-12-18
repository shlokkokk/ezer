package com.shlok.ezer.core.safety.guard

import com.shlok.ezer.core.model.Part
import kotlinx.serialization.json.JsonObject

interface OffScreenGuard {
    
    val stop: GuardVerdict?

    
    fun exhausted(tool: String): JsonObject?

    
    fun capTimeout(call: Part.ToolCall, args: JsonObject): Part.ToolCall

    
    fun result(tool: String, args: JsonObject, content: JsonObject): List<GuardVerdict>
}
