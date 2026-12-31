package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.miniapp.MiniAppEntry
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.Suggestion
import com.shlok.ezer.core.engine.prompt.Prompts
import kotlinx.serialization.json.JsonPrimitive

/** Ideas for what a mini app could do next, drafted when something about its use stands out. */
object Suggestions {
    const val MAX: Int = 3
    const val WINDOW_MS: Long = 7L * 24 * 60 * 60 * 1000
    const val TEXT_MAX: Int = 40
    const val GOAL_MAX: Int = 120

    /** The [signals] that are worth asking the model about. The same one is not looked at twice within [WINDOW_MS]. */
    fun shouldDraft(entry: MiniAppEntry, signals: Set<String>, nowMs: Long): Set<String> {
        if (entry.suggestions.size >= MAX) return emptySet()
        val last = entry.drafted.toList() + entry.suggestions.map { it.signal to it.atMs }
        return signals - last.filter { (_, atMs) -> nowMs - atMs < WINDOW_MS }.mapTo(HashSet()) { it.first }
    }

    fun prompt(m: MiniAppManifest, card: String, signals: Set<String>, userWords: String): String = Prompts.fill(
        Prompts.role("miniapp_suggest"),
        mapOf(
            "signals" to signals.sorted().joinToString(", "), "text_max" to TEXT_MAX, "goal_max" to GOAL_MAX, "words" to Untrusted.wrap(userWords.trim(), "user"),
            "card" to Untrusted.wrap(card.trim().ifEmpty { listOf(m.name, m.description).filter(String::isNotBlank).joinToString("\n") }, "miniapp"),
        ),
    )

    /** Null when there is no idea in [reply], or one that does not fit on the button. */
    fun parse(reply: String, signal: String, nowMs: Long, id: String): Suggestion? {
        val said = firstJsonObject(reply) ?: return null
        fun words(key: String, max: Int) = (said[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.length in 1..max }
        return Suggestion(id, words("text", TEXT_MAX) ?: return null, words("goal", GOAL_MAX) ?: return null, signal, nowMs)
    }

    /** The newest [MAX] stay. */
    fun add(entry: MiniAppEntry, s: Suggestion): MiniAppEntry = entry.copy(
        suggestions = (entry.suggestions.filter { it.id != s.id } + s).sortedByDescending { it.atMs }.take(MAX),
        drafted = entry.drafted + (s.signal to maxOf(s.atMs, entry.drafted[s.signal] ?: s.atMs)),
    )
}
