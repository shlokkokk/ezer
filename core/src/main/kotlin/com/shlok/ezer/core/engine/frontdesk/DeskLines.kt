package com.shlok.ezer.core.engine.frontdesk

private val SCREEN_POSITION = Regex("""[\[(]\s*\d+\s*,\s*\d+\s*[\])]""")
private val SPACES = Regex("""\s+""")

/** A step as a person would say it: without positions on the screen, on one line. */
fun stripDetails(text: String): String = text.replace(SCREEN_POSITION, "").replace(SPACES, " ").trim()

fun deskLine(narration: String?): String? = stripDetails(narration.orEmpty()).ifEmpty { null }
