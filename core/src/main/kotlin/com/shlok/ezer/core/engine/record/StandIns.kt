package com.shlok.ezer.core.engine.record

import kotlinx.serialization.json.JsonPrimitive

internal enum class Private { Name, Text, Email, Address, File, Digits, Secret }

/**
 * Private values and what stands for them. The same value always gets the same stand-in, in upper or lower case. Numbers and keys keep their
 * length and shape, so that code which looks for a phone number or a key still finds one.
 */
internal class StandIns(private val taken: (String) -> Boolean) {
    private val byValue = LinkedHashMap<String, String>()
    private val spelled = LinkedHashMap<String, String>()
    private val counts = HashMap<Private, Int>()
    private var pattern: Regex? = null
    private var exact: Regex? = null

    val values: Set<String> get() = spelled.filter { it.key != it.value }.keys

    /** [value] stays as it is, also where a part of it is private elsewhere. */
    fun keep(value: String) = put(value, value)

    fun add(kind: Private, raw: String) {
        val value = raw.trim()
        if (value.length < 2 || value.lowercase() in byValue) return
        var made: String
        do { made = make(kind, value, counts.merge(kind, 1, Int::plus)!!) } while (taken(made))
        put(value, made)
    }

    private fun put(value: String, made: String) {
        for (form in listOf(value, escaped(value), escaped(escaped(value)))) {
            byValue.putIfAbsent(form.lowercase(), made)
            spelled.putIfAbsent(form, made)
        }
        pattern = null
        exact = null
    }

    /** Text inside of a JSON text is written with backslashes. */
    private fun escaped(s: String) = JsonPrimitive(s).toString().let { it.substring(1, it.length - 1) }

    private fun make(kind: Private, value: String, n: Int): String = when (kind) {
        Private.Name -> asLong("Person $n", value)
        Private.Text -> asLong("Text $n", value)
        Private.Email -> "person$n@example.com"
        Private.Address -> (HOST.find(value)?.value ?: "https://example.com") + "/page-$n"
        Private.File -> "file-$n" + value.substringAfterLast('.', "").let { if (it.length in 1..5) ".$it" else "" }
        Private.Digits -> digits(value, n)
        Private.Secret -> secret(value, n)
    }

    /** The app shortens long texts and counts tokens by length, so a stand-in is as long as the value where it can be. */
    private fun asLong(name: String, value: String) = if (name.length + 1 >= value.length) name else "$name " + "x".repeat(value.length - name.length - 1)

    /** [part] is the start or the end of [whole], and gets the same part of its stand-in. */
    fun addPart(whole: String, part: String) {
        val made = byValue[whole.lowercase()] ?: return
        if (part.lowercase() in byValue || part.length >= made.length) return
        put(part, if (whole.startsWith(part)) made.take(part.length) else made.takeLast(part.length))
    }

    private fun digits(value: String, n: Int): String {
        val places = value.count(Char::isDigit)
        val number = ("9" + n.toString().padStart(places - 1, '0')).takeLast(places)
        var i = 0
        return value.map { if (it.isDigit()) number[i++] else it }.joinToString("")
    }

    private fun secret(value: String, n: Int): String {
        val start = SECRET_START.find(value)?.value.orEmpty()
        val fill = "Standin$n" + "x".repeat(value.length)
        var i = 0
        return start + value.drop(start.length).map { if (it.isLetterOrDigit()) fill[i++] else it }.joinToString("")
    }

    private fun regex(values: Collection<String>, vararg options: RegexOption) = Regex(
        values.sortedByDescending { it.length }.joinToString("|") { v ->
            (if (v.first().isWord()) START else "") + Regex.escape(v) + (if (v.last().isWord()) "(?![\\p{L}\\p{N}])" else "")
        }, options.toSet(),
    )

    /** Languages without spaces have no word edges, so a value in them is found anywhere. */
    private fun Char.isWord() = isLetterOrDigit() && Character.UnicodeScript.of(code) in setOf(
        Character.UnicodeScript.LATIN, Character.UnicodeScript.COMMON, Character.UnicodeScript.CYRILLIC, Character.UnicodeScript.GREEK,
        Character.UnicodeScript.ARABIC, Character.UnicodeScript.HEBREW, Character.UnicodeScript.DEVANAGARI)

    /** [spelling]: only values in exactly this spelling, for the app's own texts, where "will" is no name. */
    fun apply(text: String, spelling: Boolean = false): String = apply(text, emptyList(), spelling).first

    /** Also tells where the places [cuts] of the old text are in the new one. A place inside of a private value moves to its start. */
    fun apply(text: String, cuts: List<Int>, spelling: Boolean = false): Pair<String, List<Int>> {
        if (byValue.isEmpty() || text.isEmpty()) return text to cuts
        val re = if (spelling) exact ?: regex(spelled.keys).also { exact = it }
        else pattern ?: regex(byValue.keys, RegexOption.IGNORE_CASE).also { pattern = it }
        val out = StringBuilder()
        val moved = cuts.toMutableList()
        var from = 0
        for (m in re.findAll(text)) {
            out.append(text, from, m.range.first)
            cuts.forEachIndexed { i, c ->
                if (c in from..m.range.first) moved[i] = out.length - (m.range.first - c) else if (c in m.range) moved[i] = out.length
            }
            out.append(byValue[m.value.lowercase()] ?: spelled[m.value] ?: "Text")
            from = m.range.last + 1
        }
        cuts.forEachIndexed { i, c -> if (c >= from) moved[i] = out.length + (c - from) }
        return out.append(text, from, text.length).toString() to moved
    }

    private companion object {
        /** Not in the middle of a word. In a JSON text the letter before can belong to a line break, written as \\n. */
        const val START = "(?:(?<![\\p{L}\\p{N}])|(?<=\\\\[nrt]))"
        val HOST = Regex("^[a-z][a-z0-9+.-]*://[^/?#\\s]+", RegexOption.IGNORE_CASE)
        val SECRET_START = Regex("^(?:Bearer\\s+|sk-|AIza|AQ\\.|gh[pousr]_|eyJ)")
    }
}
