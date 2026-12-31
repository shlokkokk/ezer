package com.shlok.ezer.core.engine.model

/** Knows which places of a growing Markdown text are code: between ``` or ~~~ lines, between backticks, or far indented. */
internal class CodeMarks(private val text: CharSequence) {
    private var open: String? = null
    private var fenced = false
    /** How far the current line is indented, or -1 after its first letter. */
    private var indent = 0
    /** The whole line counts as code. */
    private var far = false
    /** How far [closes] has looked, what it found there, and whether the line there is empty so far. */
    private var looked = 0
    private var closedAt = -1
    private var blank = false

    val inside get() = open != null || far

    /**
     * From [at] on: the end of a stretch that is plain text or code. The same place means that a '<' outside of code stands there.
     * Null when the text has to grow before one can tell.
     */
    fun advance(at: Int, ended: Boolean): Int? {
        val c = text[at]
        if (c == '<') {
            if (open != null && !fenced && !far) {
                val closes = closes(at, ended) ?: return null
                if (!closes) open = null
            }
            if (!inside) return at
        }
        if (c != '`' && c != '~') {
            var to = at + 1
            while (to < text.length && text[to] != '<' && text[to] != '`' && text[to] != '~') to++
            return to
        }
        var run = at
        while (run < text.length && text[run] == c) run++
        if (ended) return run
        if (run == text.length) return null
        // Only a line of its own ends a fence.
        return if (fenced && indent >= 0 && restIsBlank(run) == null) null else run
    }

    /** A backtick that nobody closes in its paragraph is only a letter. Null when the text has to grow before one can tell. */
    private fun closes(from: Int, ended: Boolean): Boolean? {
        if (looked < from) { looked = from; blank = false }
        while (looked < text.length) {
            if (closedAt == looked) return true
            when (val c = text[looked]) {
                '`' -> {
                    var end = looked
                    while (end < text.length && text[end] == c) end++
                    if (end == text.length && !ended) return null
                    if (end - looked == open!!.length) { closedAt = looked; return true }
                    looked = end - 1
                    blank = false
                }
                '\n' -> if (blank) return false else blank = true
                ' ', '\t', '\r' -> Unit
                else -> blank = false
            }
            looked++
        }
        return if (ended) false else null
    }

    /** With the whole text there: forgets a backtick that nobody closes. */
    fun settle(at: Int) {
        if (open != null && !fenced && closes(at, ended = true) == false) open = null
    }

    /** Something that is not part of the text ended here. */
    fun jumped() { indent = -1 }

    /** Has to be told of every stretch, in order. */
    fun passed(from: Int, to: Int) {
        var at = from
        while (at < to) {
            val c = text[at]
            if (c == '`' || c == '~') {
                var run = at
                while (run < to && text[run] == c) run++
                mark(text.substring(at, run), run)
                indent = -1
                at = run
                continue
            }
            when {
                c == '\n' -> {
                    // An empty line ends a paragraph, and with it a backtick that nobody closed.
                    if (indent >= 0 && !fenced) open = null
                    indent = 0
                    far = false
                }
                indent >= 0 && c == ' ' -> indent++
                indent >= 0 && c == '\t' -> indent += CODE_INDENT
                c != '\r' -> indent = -1
            }
            if (indent >= CODE_INDENT) far = true
            at++
        }
    }

    private fun mark(run: String, end: Int) {
        val now = open
        when {
            now == null && indent >= 0 && run.length >= FENCE -> { open = run; fenced = true }
            now == null -> if (run[0] == '`') {
                open = run
                fenced = false
                looked = end
                closedAt = -1
                blank = false
            }
            fenced -> if (indent >= 0 && run.startsWith(now) && restIsBlank(end) != false) { open = null; fenced = false }
            run == now -> open = null
        }
    }

    /** Null while the line is not complete. */
    private fun restIsBlank(from: Int): Boolean? {
        for (at in from until text.length) if (text[at] == '\n') return true else if (!text[at].isWhitespace()) return false
        return null
    }

    private companion object {
        const val CODE_INDENT = 4
        const val FENCE = 3
    }
}
