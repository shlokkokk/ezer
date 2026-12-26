package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot

/** Finds what an app says when one has done something too often. */
object LimitNotice {
    /** Longer ones explain, they do not announce. */
    private const val MAX_CHARS = 120

    /** Without spaces. */
    val WORDS: List<String> = listOf(
        "nomoreattempts", "attemptsusedup", "quotaexceeded", "quotausedup", "outofattempts", "limitreached", "reachedthelimit", "reachedyourlimit", "reachedthedailylimit", "reachedyourdailylimit",
        "dailylimit", "tryagaintomorrow", "comebacktomorrow", "toomanyrequests", "doingthattoooften", "toomanyattempts", "limitexceeded", "limitusedup",
    )
    private val REACHED = Regex("(reached|exceeded|hit)[^,.!?]{0,16}(limit|quota|cap)")

    /** The notice on [after] that was not there [before]. */
    fun find(before: ScreenSnapshot?, after: ScreenSnapshot?): String? {
        if (after == null) return null
        val old = before?.let(::texts).orEmpty().toSet()
        return texts(after).firstOrNull { it !in old && it.length <= MAX_CHARS && says(it) }
    }

    private fun says(text: String): Boolean {
        val plain = text.lowercase().filterNot(Char::isWhitespace)
        return WORDS.any { it in plain } || REACHED.containsMatchIn(plain)
    }

    private fun texts(s: ScreenSnapshot): List<String> = (s.elements.filter { !it.editable && !it.secret }.map { it.name } + listOfNotNull(s.web?.dialog?.message)).map { it.trim() }.filter { it.isNotEmpty() }
}
