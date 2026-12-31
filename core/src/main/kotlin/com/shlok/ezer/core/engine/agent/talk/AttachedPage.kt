package com.shlok.ezer.core.engine.agent.talk

import com.shlok.ezer.core.engine.model.takeWhole

/** The web page a message is about, written above the user's words. Saved chats hold this text, so its form must not change. */
object AttachedPage {
    const val HEADER = "[Web page I'm viewing in Ezer's browser. It is attached to this task as your current web tab.]"
    const val END = "[End of page]"
    const val MAX_TITLE = 200
    const val MAX_SELECTION = 2000
    const val MAX_URL = 1000
    private const val TITLE = "Title: "
    private const val ADDRESS = "URL: "
    private const val SELECTION = "Selected text:"
    private val SPACES = Regex("\\s+")

    data class Page(val url: String, val title: String, val selection: String? = null)
    data class Parsed(val page: Page?, val words: String)

    fun compose(page: Page, words: String): String = buildString {
        append(HEADER)
        inOneLine(page.title, MAX_TITLE).let { if (it.isNotEmpty()) append("\n$TITLE$it") }
        append("\n$ADDRESS${inOneLine(page.url, MAX_URL)}")
        clip(page.selection)?.let { append("\n$SELECTION\n").append(it.lines().joinToString("\n") { line -> "| $line" }) }
        append("\n$END")
        words.trim().let { if (it.isNotEmpty()) append("\n\n$it") }
    }

    fun parse(text: String): Parsed {
        val lines = text.lines()
        val end = if (has(text)) lines.indexOfFirst { it.trim() == END } else -1
        if (end < 0) return Parsed(null, text)
        val head = lines.subList(1, end)
        val mark = head.indexOfFirst { it.trim() == SELECTION }.let { if (it < 0) head.size else it }
        // A page's own text is behind a bar, so it cannot pass for a title or an address.
        val selected = head.drop(mark).filter { it.startsWith("|") }.joinToString("\n") { it.drop(1).removePrefix(" ") }.trim()
        fun field(name: String) = head.lastOrNull { it.startsWith(name) }?.removePrefix(name)?.trim().orEmpty()
        return Parsed(Page(field(ADDRESS), field(TITLE), selected.ifEmpty { null }), lines.drop(end + 1).joinToString("\n").trim())
    }

    fun has(text: String): Boolean = text.lineSequence().first().trim() == HEADER

    fun words(text: String): String = parse(text).words

    /** The selected text as it is sent along: no spaces at line ends, not too long, and without the mark that ends the page. */
    fun clip(selection: String?): String? {
        val t = selection?.lines()?.joinToString("\n") { it.trimEnd() }?.trim().orEmpty()
        if (t.isEmpty()) return null
        return (if (t.length > MAX_SELECTION) t.takeWhole(MAX_SELECTION).trimEnd() + "…" else t).replace(END, "[End]")
    }

    private fun inOneLine(s: String, max: Int) = s.replace(SPACES, " ").trim().takeWhole(max)
}
