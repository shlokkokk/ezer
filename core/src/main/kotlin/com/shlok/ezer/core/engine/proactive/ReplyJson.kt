package com.shlok.ezer.core.engine.proactive

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

internal object ReplyJson {
    const val MAX_CHARS = 32_000
    const val MAX_STARTS = 200

    sealed interface Ending {
        data class Value(val element: JsonElement) : Ending
        data object None : Ending
        data object GaveUp : Ending
    }

    private val strictJson = Json { isLenient = false; ignoreUnknownKeys = false }
    private val OPEN_FENCE = Regex("^```(?:json)?[ \\t]*\\r?\\n", RegexOption.IGNORE_CASE)
    private val CLOSE_FENCE = Regex("\\r?\\n```[ \\t]*$")

    fun normalise(raw: String): String {
        val trimmed = raw.trim()
        val openMatch = OPEN_FENCE.find(trimmed) ?: return trimmed
        val afterOpen = trimmed.substring(openMatch.range.last + 1)
        val closeMatch = CLOSE_FENCE.find(afterOpen) ?: return trimmed
        return afterOpen.substring(0, closeMatch.range.first).trim()
    }

    fun ending(raw: String): Ending {
        if (raw.length > MAX_CHARS) return Ending.None
        val s = normalise(raw)
        if (s.isEmpty() || (s.last() != '}' && s.last() != ']')) return Ending.None
        val wantClose = s.last()
        val wantOpen = if (wantClose == '}') '{' else '['

        var starts = 0
        for (i in s.indices) {
            if (s[i] != wantOpen) continue
            starts++
            if (starts > MAX_STARTS) return Ending.GaveUp
            val candidate = s.substring(i)
            val parsed = try {
                strictJson.parseToJsonElement(candidate)
            } catch (_: Exception) {
                null
            }
            if (parsed != null) return Ending.Value(parsed)
        }
        return Ending.None
    }
}
