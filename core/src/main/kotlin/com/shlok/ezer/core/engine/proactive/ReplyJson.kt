package com.shlok.ezer.core.engine.proactive

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Finds the JSON at the end of an answer. Models often write a sentence before it, or put it in a code block. */
internal object ReplyJson {
    const val MAX_CHARS = 32_000
    const val MAX_STARTS = 200

    sealed interface Ending {
        data class Value(val element: JsonElement) : Ending
        data object None : Ending

        /** There were more places to try than is worth it. */
        data object GaveUp : Ending
    }

    private const val FENCE = "```"

    /** Takes off the code block around an answer. A block marked as another language stays, so that it is not read as JSON. */
    fun normalise(raw: String): String {
        val text = raw.trim()
        val open = text.startsWith(FENCE) && text.substringBefore('\n').removePrefix(FENCE).trim().lowercase() in setOf("", "json")
        val inside = if (open) text.substringAfter('\n', missingDelimiterValue = "") else text
        return inside.trimEnd().removeSuffix(FENCE).trim()
    }

    fun ending(text: String): Ending {
        val opening = when (text.lastOrNull()) {
            '}' -> '{'
            ']' -> '['
            else -> return Ending.None
        }
        val starts = generateSequence(text.indexOf(opening)) { text.indexOf(opening, it + 1) }.takeWhile { it >= 0 }
        for ((tried, start) in starts.withIndex()) {
            if (tried == MAX_STARTS) return Ending.GaveUp
            read(text.substring(start))?.let { return Ending.Value(it) }
        }
        return Ending.None
    }

    private fun read(json: String): JsonElement? {
        val value = try {
            Json.parseToJsonElement(json)
        } catch (_: SerializationException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        } catch (_: StackOverflowError) {
            return null
        }
        return value.takeIf(::strict)
    }

    private val NUMBER = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")

    /** The parser lets words without quotes through. Those are not JSON. */
    private fun strict(root: JsonElement): Boolean {
        val left = ArrayDeque(listOf(root))
        while (left.isNotEmpty()) {
            when (val e = left.removeLast()) {
                is JsonObject -> left.addAll(e.values)
                is JsonArray -> left.addAll(e)
                is JsonPrimitive -> if (!e.isString && e.content !in WORDS && !NUMBER.matches(e.content)) return false
            }
        }
        return true
    }

    private val WORDS = setOf("true", "false", "null")
}
