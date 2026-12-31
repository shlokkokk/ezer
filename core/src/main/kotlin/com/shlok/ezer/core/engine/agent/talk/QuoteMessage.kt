package com.shlok.ezer.core.engine.agent.talk

import com.shlok.ezer.core.engine.model.takeWhole

/** An earlier message quoted above the user's words. Saved chats hold this text, so its form must not change. */
object QuoteMessage {
    enum class From(val header: String) {
        Ezer("> [Quoting your earlier reply]"),
        You("> [Quoting my earlier message]"),
    }

    const val MAX_CHARS = 1000

    data class Quote(val from: From, val text: String)
    data class Parsed(val quote: Quote?, val words: String)

    fun clip(text: String, max: Int = MAX_CHARS): String = text.trim().let { if (it.length > max) it.takeWhole(max).trimEnd() + "…" else it }

    fun compose(quote: Quote?, words: String, max: Int = MAX_CHARS): String {
        val body = clip(quote?.text.orEmpty(), max)
        if (quote == null || body.isEmpty()) return words
        val block = body.lines().fold(quote.from.header) { all, line -> all + if (line.isBlank()) "\n>" else "\n> $line" }
        return if (words.isEmpty()) block else "$block\n\n$words"
    }

    fun parse(text: String): Parsed {
        val lines = text.lines()
        val from = From.entries.find { it.header == lines.first().trim() } ?: return Parsed(null, text)
        val quoted = lines.drop(1).takeWhile { it.startsWith(">") }
        val said = lines.drop(1 + quoted.size).joinToString("\n").trim()
        return Parsed(Quote(from, quoted.joinToString("\n") { it.drop(1).removePrefix(" ") }.trim()), said)
    }

    fun words(text: String): String = parse(text).words
}
