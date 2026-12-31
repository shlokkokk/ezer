package com.shlok.ezer.core.engine.safety.gate

/**
 * Takes a command line apart the way the shell does. Gives up on everything whose meaning is only known when it runs, and on output into a
 * file: then [commands] returns null.
 */
internal class ShellWords private constructor(private val line: String) {
    private class Unclear : Exception(null, null, false, false)

    private var at = 0
    private val done = ArrayList<List<String>>()
    private var words = ArrayList<String>()
    private var word: StringBuilder? = null

    /** Signs of the word that the shell itself reads: "{a,b}" becomes two words, "-c*" the name of a file. */
    private var bare = StringBuilder()

    private fun run(): List<List<String>> {
        while (at < line.length) {
            val c = line[at++]
            when {
                c == '\\' -> if (at == line.length) put(c, quoted = true) else if (line[at] != '\n') put(line[at++], quoted = true) else at++
                c == '\'' -> inQuotes(line.indexOf('\'', at).also { if (it < 0) throw Unclear() })
                c == '"' -> inDoubleQuotes()
                c == '`' || c == '$' -> throw Unclear()
                c == '>' || c == '&' && peek() == '>' -> { if (c == '&') at++; writesTo() }
                c == '<' -> readsFrom()
                c in ";&|\n()" -> endCommand()
                c.isWhitespace() -> endWord()
                else -> put(c, quoted = false)
            }
        }
        endCommand()
        return done
    }

    private fun peek() = line.getOrNull(at)

    private fun put(c: Char, quoted: Boolean) {
        word = (word ?: StringBuilder()).append(c)
        if (!quoted) bare.append(c)
    }

    private fun inQuotes(end: Int) {
        word = (word ?: StringBuilder()).append(line, at, end)
        at = end + 1
    }

    private fun inDoubleQuotes() {
        word = word ?: StringBuilder()
        while (true) {
            val c = line.getOrNull(at++) ?: throw Unclear()
            when {
                c == '"' -> return
                c == '`' || c == '$' -> throw Unclear()
                c == '\\' && peek() == '\n' -> at++
                c == '\\' && peek().let { it != null && it in "\\\"$`" } -> put(line[at++], quoted = true)
                else -> put(c, quoted = true)
            }
        }
    }

    /** Only into nothing or into another open output. */
    private fun writesTo() {
        endWord(isStream = true)
        if (peek() == '>' || peek() == '|') at++
        if (peek() == '&') {
            at++
            if (take { it.isDigit() || it == '-' }.isEmpty()) throw Unclear()
        } else if (target() != "/dev/null") throw Unclear()
    }

    private fun readsFrom() {
        endWord(isStream = true)
        if (peek().let { it != null && it in "<>(" } || target().let { it.isEmpty() || '$' in it || '`' in it }) throw Unclear()
    }

    private fun target(): String {
        take(Char::isWhitespace)
        return take { !it.isWhitespace() && it !in ";&|()<>" }
    }

    private inline fun take(which: (Char) -> Boolean): String {
        val from = at
        while (at < line.length && which(line[at])) at++
        return line.substring(from, at)
    }

    /** [isStream]: in "2>" the number is no word. */
    private fun endWord(isStream: Boolean = false) {
        val text = word?.toString()
        val open = bare.toString()
        word = null
        bare = StringBuilder()
        if (text == null || isStream && text.all(Char::isDigit) || open == "{" || open == "}") return
        if ('{' in open && ',' in open || text.startsWith("-") && open.any { it in "*?[" }) throw Unclear()
        words += text
    }

    private fun endCommand() {
        endWord()
        if (words.isNotEmpty()) done += words
        words = ArrayList()
    }

    companion object {
        fun commands(line: String): List<List<String>>? = try { ShellWords(line).run() } catch (_: Unclear) { null }
    }
}
