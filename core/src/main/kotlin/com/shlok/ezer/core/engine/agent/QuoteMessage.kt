package com.shlok.ezer.core.engine.agent

/**
 * Formats and strips quoted message prefixes from Ezer or the user.
 */
object QuoteMessage {
    const val MAX_CHARS = 1000

    enum class From(val label: String) {
        Ezer("Ezer"),
        You("You"),
    }

    private val QUOTE_PREFIX_RE = Regex("^(?:>\\s*\\[(?:Ezer|You)\\]\\s*|Replying to (?:Ezer|You):\\s*)")

    fun format(from: From, text: String): String {
        val clipped = text.trim().take(MAX_CHARS).replace("\n", "\n> ")
        return "> [${from.label}] $clipped"
    }

    fun strip(text: String): String =
        text.lineSequence()
            .filterNot { line ->
                val t = line.trimStart()
                t.startsWith("> [Ezer]") || t.startsWith("> [You]") || QUOTE_PREFIX_RE.containsMatchIn(t)
            }
            .joinToString("\n")
            .trim()
}
