package com.shlok.ezer.core.engine.miniapp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** The first JSON object in what a model answered, which may have words around it. */
internal fun firstJsonObject(text: String): JsonObject? = generateSequence(text.indexOf('{')) { text.indexOf('{', it + 1) }.takeWhile { it >= 0 }
    .firstNotNullOfOrNull { start -> endOfObject(text, start)?.let { end -> runCatching { Json.parseToJsonElement(text.substring(start, end)) }.getOrNull() as? JsonObject } }

/** Behind the brace that closes the one at [start]. Braces in quotes do not count. */
private fun endOfObject(text: String, start: Int): Int? {
    var open = 0
    var quoted = false
    var at = start
    while (at < text.length) {
        when (text[at]) {
            '\\' -> if (quoted) at++
            '"' -> quoted = !quoted
            '{' -> if (!quoted) open++
            '}' -> if (!quoted && --open == 0) return at + 1
        }
        at++
    }
    return null
}
