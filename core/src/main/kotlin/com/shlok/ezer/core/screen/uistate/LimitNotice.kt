package com.shlok.ezer.core.screen.uistate

object LimitNotice {
    
    val WORDS = listOf(
        "nomoreattempts", "attemptsusedup", "quotaexceeded", "quotausedup", "outofattempts",
        "limitreached", "reachedthelimit", "reachedyourlimit", "reachedthedailylimit", "reachedyourdailylimit", "dailylimit",
        "tryagaintomorrow", "comebacktomorrow", "toomanyrequests", "doingthattoooften", "toomanyattempts", "limitexceeded", "limitusedup",
    )

    
    private val REACHED = Regex("(reached|exceeded|hit)[^,.!?]{0,16}(limit|quota|cap)")

    
    private const val MAX_CHARS = 120

    
    fun find(before: ScreenSnapshot?, after: ScreenSnapshot?): String? {
        after ?: return null
        val earlier = before?.let(::texts).orEmpty().map(::compact).toSet()
        return texts(after).firstOrNull { t ->
            val c = compact(t)
            c.length <= MAX_CHARS && c !in earlier && (WORDS.any { it in c } || REACHED.containsMatchIn(c))
        }?.trim()
    }

    private fun texts(s: ScreenSnapshot): List<String> =
        s.elements.filter { !it.editable && !it.hint && it.name.isNotBlank() }.map { it.name } + listOfNotNull(s.web?.dialog?.message)

    private fun compact(t: String) = t.filterNot(Char::isWhitespace).lowercase()
}
