package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.MiniAppEntry
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.Suggestion
import com.shlok.ezer.core.model.ModelJson
import com.shlok.ezer.core.model.takeWhole
import com.shlok.ezer.core.prompt.Prompts
import kotlinx.serialization.json.JsonPrimitive

/** Drafts, deduplicates, and caps improvement suggestions for mini apps. */
object Suggestions {
    const val MAX = 3
    const val WINDOW_MS = 7L * 24 * 60 * 60 * 1000L
    const val TEXT_MAX = 40
    const val GOAL_MAX = 120

    fun shouldDraft(entry: MiniAppEntry, signals: Set<String>, nowMs: Long): Set<String> {
        if (entry.suggestions.size >= MAX) return emptySet()
        return signals.filter { signal ->
            val lastAt = entry.drafted[signal] ?: return@filter true
            nowMs - lastAt >= WINDOW_MS
        }.toSet()
    }

    fun prompt(manifest: MiniAppManifest?, card: String, signals: Set<String>, userWords: String): String =
        Prompts.fill(
            Prompts.role("miniapp_suggest"),
            mapOf(
                "name" to manifest?.name.orEmpty(),
                "signals" to signals.sorted().joinToString(", "),
                "card" to card,
                "words" to userWords,
                "text_max" to TEXT_MAX,
                "goal_max" to GOAL_MAX,
            ),
        )

    fun parse(reply: String, signal: String, nowMs: Long, id: String): Suggestion? {
        val obj = ModelJson.firstObject(reply) ?: return null
        val text = (obj["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?.takeIf { it.isNotEmpty() }?.takeWhole(TEXT_MAX) ?: return null
        val goal = (obj["goal"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?.takeIf { it.isNotEmpty() }?.takeWhole(GOAL_MAX) ?: return null
        return Suggestion(id = id, text = text, goal = goal, signal = signal, atMs = nowMs)
    }

    fun add(entry: MiniAppEntry, suggestion: Suggestion): MiniAppEntry {
        val kept = (entry.suggestions + suggestion).takeLast(MAX)
        val drafted = entry.drafted + (suggestion.signal to suggestion.atMs)
        return entry.copy(suggestions = kept, drafted = drafted)
    }
}
