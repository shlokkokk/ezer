package com.shlok.ezer.core.engine.knowledge

/** Finds names in what the user wrote. A name that begins or ends with a letter or digit must stand on its own: "clock" is not in "clockwise". */
internal object NameInText {
    fun places(text: String, name: String): Sequence<IntRange> =
        if (name.isEmpty()) emptySequence()
        else generateSequence(text.indexOf(name)) { text.indexOf(name, it + 1) }.takeWhile { it >= 0 }
            .map { it until it + name.length }
            .filter { standsAlone(text, name, it.first) && (!plain(name.first()) || text.getOrNull(it.first - 1)?.let(::plain) != true) }

    /** Whether [name] is at [at] and does not go on as another word. */
    fun isAt(text: String, name: String, at: Int): Boolean = text.startsWith(name, at) && standsAlone(text, name, at)

    private fun standsAlone(text: String, name: String, at: Int) =
        !plain(name.last()) || text.getOrNull(at + name.length)?.let(::plain) != true

    private fun plain(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
}
