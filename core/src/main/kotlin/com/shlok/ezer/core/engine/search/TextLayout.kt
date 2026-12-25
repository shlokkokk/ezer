package com.shlok.ezer.core.engine.search

/** Builds readable text from words and breaks: trimmed lines, never more than one empty line, and code exactly as it was. */
internal class TextLayout {
    private val out = StringBuilder()
    private val line = StringBuilder()

    /** New lines before the next text. */
    private var gap = 0
    private var lead = ""
    private var code: StringBuilder? = null

    private var inCell = false
    private var cellHasWords = false
    private var cellBreak = false
    private var afterRow = false

    fun words(text: String) {
        for (c in text) {
            if (c == ' ' || c in '\t'..'\r' || c == '\u00A0') {
                if (line.isNotEmpty() && line.last() != ' ') line.append(' ')
                continue
            }
            if (cellBreak && cellHasWords) end(1)
            cellBreak = false
            cellHasWords = inCell
            afterRow = false
            if (lead.isNotEmpty()) line.append(lead).also { lead = "" }
            line.append(c)
        }
    }

    /** Goes in front of the next words. */
    fun lead(text: String) { lead = text }

    /**
     * One edge of a block or a break the author asked for. Two of them make an empty line.
     * Inside a table cell the text only goes on below, so that a row stays together.
     */
    fun edge() { if (inCell) cellBreak = true else end(gap = 1) }

    /** An empty line in any case. */
    fun apart() { if (inCell) cellBreak = true else end(gap = 2) }

    fun row() {
        inCell = false
        end(if (afterRow) 0 else 1)
    }

    fun rowEnd() {
        inCell = false
        val text = line.trimEnd().removeSuffix("|").toString()
        line.setLength(0)
        line.append(text)
        end(gap = 1)
        afterRow = true
    }

    fun cellStart() {
        inCell = true
        cellHasWords = false
        cellBreak = false
    }

    fun cellEnd(inside: Boolean) {
        lead = ""
        cellBreak = false
        inCell = inside
        if (line.isNotEmpty() && line.last() != ' ') line.append(' ')
        line.append("| ")
    }

    fun codeStart() {
        apart()
        code = StringBuilder()
    }

    fun code(text: String) { code?.append(text) }

    fun codeEnd() {
        val text = code?.lines().orEmpty().dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }.joinToString("\n")
        code = null
        if (text.isNotEmpty()) emit(text)
        gap = 2
    }

    fun finish(): String {
        end(gap = 0)
        return out.toString()
    }

    private fun end(gap: Int) {
        val text = line.trim().toString()
        line.setLength(0)
        if (text.isNotEmpty()) emit(text)
        this.gap = minOf(2, this.gap + gap)
    }

    private fun emit(text: String) {
        if (out.isNotEmpty()) out.append(if (gap == 2) "\n\n" else "\n")
        out.append(text)
        gap = 0
    }
}
