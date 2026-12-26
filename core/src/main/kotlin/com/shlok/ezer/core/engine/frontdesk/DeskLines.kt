package com.shlok.ezer.core.engine.frontdesk

private val COORD_PAIR = Regex("""[\[(]\s*\d+\s*,\s*\d+\s*[\])]""")
private val WHITESPACE_RUN = Regex("""\s+""")

fun stripDetails(text: String): String =
    text.replace(COORD_PAIR, " ").replace(WHITESPACE_RUN, " ").trim()

fun deskLine(narration: String?): String? =
    narration?.let(::stripDetails)?.takeIf { it.isNotEmpty() }
