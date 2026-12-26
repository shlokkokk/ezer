package com.shlok.ezer.core.engine.agent

/**
 * Captures list/table narration emitted alongside tool calls and merges it back
 * into the final answer if less than 50% of its lines appear in the answer.
 */
object AnswerCarry {
    const val MIN_ROWS = 2
    const val MIN_LINE = 6
    const val KEEP_SHARE = 0.5

    private val ROW_RE = Regex("^\\s*(?:[-*+]\\s+|\\d+[.)]\\s+|\\|.+\\|\\s*)")
    private val NON_TEXT_RE = Regex("[^\\p{L}\\p{N}]+")

    fun extractBody(narration: String?): String? {
        if (narration.isNullOrBlank()) return null
        val rows = narration.lineSequence()
            .map { it.trimEnd() }
            .filter { ROW_RE.containsMatchIn(it) && normalize(it).length >= MIN_LINE }
            .toList()
        return if (rows.size >= MIN_ROWS) rows.joinToString("\n") else null
    }

    fun merge(answer: String, carriedBody: String?): String {
        if (carriedBody.isNullOrBlank()) return answer
        val bodyLines = carriedBody.lineSequence()
            .map { it.trim() }
            .filter { normalize(it).length >= MIN_LINE }
            .toList()
        if (bodyLines.size < MIN_ROWS) return answer

        val normalizedAnswer = normalize(answer)
        val matched = bodyLines.count { normalize(it) in normalizedAnswer }
        val share = matched.toDouble() / bodyLines.size.toDouble()
        if (share >= KEEP_SHARE) return answer

        return if (answer.isBlank()) carriedBody else "$answer\n\n$carriedBody"
    }

    private fun normalize(text: String): String =
        NON_TEXT_RE.replace(text.lowercase(), "")
}
