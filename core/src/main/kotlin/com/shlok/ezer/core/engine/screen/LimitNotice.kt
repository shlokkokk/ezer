package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot

/** Finds what an app says when one has done something too often. */
object LimitNotice {
    /** Longer ones explain, they do not announce. Counted without spaces. */
    private const val MAX_CHARS = 120

    /** Without spaces. */
    val WORDS: List<String> = listOf(
        "nomoreattempts", "attemptsusedup", "quotaexceeded", "quotausedup", "outofattempts", "limitreached", "reachedthelimit", "reachedyourlimit", "reachedthedailylimit", "reachedyourdailylimit",
        "dailylimit", "tryagaintomorrow", "comebacktomorrow", "toomanyrequests", "doingthattoooften", "toomanyattempts", "limitexceeded", "limitusedup",
    )
    private val REACHED = Regex("(reached|exceeded|hit)[^,.!?]{0,16}(limit|quota|cap)")

    /** The notice on [after] that was not there [before], no longer than a line. */
    fun find(before: ScreenSnapshot?, after: ScreenSnapshot?): String? {
        if (after == null) return null
        val old = before?.let(::texts).orEmpty().mapTo(HashSet(), ::plain)
        return texts(after).firstOrNull { text -> plain(text).let { it.length <= MAX_CHARS && it !in old && says(it) } }?.trim()?.take(MAX_CHARS)
    }

    private fun says(plain: String): Boolean = WORDS.any { it in plain } || REACHED.containsMatchIn(plain)

    private fun plain(text: String): String = text.lowercase().filterNot(Char::isWhitespace)

    /** Neither what somebody typed nor what a field asks for. */
    private fun texts(s: ScreenSnapshot): List<String> = s.elements.filter { !it.editable && !it.hint && !it.secret }.map { it.name } + listOfNotNull(s.web?.dialog?.message)
}
