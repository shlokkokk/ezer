package com.shlok.ezer.core.frontdesk

private val COORDINATE_PATTERN = Regex("""[\[\(]\s*\d+\s*,\s*\d+\s*[\]\)]""")

private val WHITESPACE_RUN = Regex("""\s+""")

fun stripDetails(text: String): String =
    WHITESPACE_RUN.replace(COORDINATE_PATTERN.replace(text, ""), " ").trim()

fun deskLine(narration: String?): String? =
    narration?.let(::stripDetails)?.ifBlank { null }
