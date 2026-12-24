package com.shlok.ezer.core.translate

/**
 * A language nobody speaks: English with accents, a third longer and between marks. A page shown in it tells at once which
 * words are not in a `strings/en.yaml` and where a longer language would be cut off.
 */
object TestLanguage {
    const val TAG = "qps"
    private const val PLAIN = "aceinosuyzACEINOSUYZ"
    private const val ACCENTS = "áçéíñóšúýžÁÇÉÍÑÓŠÚÝŽ"

    fun pack(english: Collection<EnglishLine>): LanguagePack = LanguagePack(TAG, "test", english.mapNotNull { line ->
        val text = longer(line)
        if (line.wordless || PackCheck.problems(line, text, TAG).isNotEmpty()) null else line.id to PackLine(line.state, text)
    }.toMap())

    private fun longer(line: EnglishLine): String {
        val start = line.text.takeWhile(Char::isWhitespace)
        val end = line.text.takeLastWhile(Char::isWhitespace)
        val words = line.text.trim()
        return start + "[" + accents(words) + "~".repeat(words.length / 3) + "]" + end
    }

    /** Braces nest as value or plural, form, value: letters at an even depth are words. */
    private fun accents(text: String): String = buildString {
        var depth = 0
        // What has to stay as it is: addresses, names, commands.
        val kept = Regex("""\S*[_/\d]\S*|--\S+|\b[A-Z]\w*""").findAll(text).flatMap { it.range }.toSet()
        text.forEachIndexed { i, c ->
            if (c == '{') depth++
            if (c == '}') depth--
            val at = PLAIN.indexOf(c)
            append(if (at >= 0 && depth % 2 == 0 && i !in kept) ACCENTS[at] else c)
        }
    }
}
