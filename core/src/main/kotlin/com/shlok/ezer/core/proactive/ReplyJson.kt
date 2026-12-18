package com.shlok.ezer.core.proactive

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal object ReplyJson {
    
    const val MAX_CHARS = 32_000
    
    const val MAX_STARTS = 200

    private val strict = Json

    sealed interface Ending {
        
        data class Value(val element: JsonElement) : Ending
        
        data object None : Ending
        
        data object GaveUp : Ending
    }

    
    fun normalise(raw: String): String {
        var s = raw.trim()
        if (s.startsWith(FENCE)) {
            val nl = s.indexOf('\n')
            val tag = (if (nl < 0) s else s.substring(0, nl)).substring(FENCE.length).trim()
            if (tag.isEmpty() || tag.equals("json", ignoreCase = true)) s = if (nl < 0) "" else s.substring(nl + 1)
        }
        s = s.trimEnd()
        if (s.endsWith(FENCE)) s = s.substring(0, s.length - FENCE.length)
        return s.trim()
    }

    
    fun ending(text: String): Ending {
        val open = when (text.lastOrNull()) {
            '}' -> '{'
            ']' -> '['
            else -> return Ending.None
        }
        var tried = 0
        var from = text.indexOf(open)
        while (from >= 0) {
            if (++tried > MAX_STARTS) return Ending.GaveUp
            val e = try { strict.parseToJsonElement(text.substring(from)) } catch (e: Exception) { null }
            if (e != null && (if (open == '{') e is JsonObject else e is JsonArray) && standard(e)) return Ending.Value(e)
            from = text.indexOf(open, from + 1)
        }
        return Ending.None
    }

    private const val FENCE = "```"

    private val NUMBER = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")

    
    private fun standard(root: JsonElement): Boolean {
        val stack = ArrayDeque<JsonElement>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            when (val e = stack.removeLast()) {
                is JsonObject -> e.values.forEach(stack::addLast)
                is JsonArray -> e.forEach(stack::addLast)
                is JsonPrimitive -> if (!e.isString && e.content != "true" && e.content != "false" && e.content != "null" &&
                    !NUMBER.matches(e.content)) return false
            }
        }
        return true
    }
}
