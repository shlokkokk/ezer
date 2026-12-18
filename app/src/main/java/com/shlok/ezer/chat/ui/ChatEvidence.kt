package com.shlok.ezer.chat.ui

fun answerParts(answer: String, evidence: String? = null): Pair<String, String?> =
    evidence?.trim()?.takeIf { it.isNotEmpty() }?.let { answer.trim() to it } ?: splitEvidence(answer)

internal const val SITE_PREFIX = "Site "

fun splitEvidence(answer: String): Pair<String, String?> {
    val m = EVIDENCE.find(answer) ?: return answer.trim() to null
    val evidence = answer.substring(m.range.last + 1).trim()
    val main = answer.substring(0, m.range.first + m.groupValues[1].length).trim()
    if (evidence.isEmpty() || main.isEmpty()) return answer.trim() to null
    return main to evidence
}

private val EVIDENCE = Regex("""(^|\n|[.!?]\s*)[\s*#>\-]*\**(?:Evidence|Basis|Sources?)\**\s*:\**""", RegexOption.IGNORE_CASE)
