package com.shlok.ezer.core.engine.agent.talk

/** Keeps the list or table a model wrote before its last step when its last message only refers to it. */
internal object AnswerCarry {
    private val ROW = Regex("^\\s*(?:\\|.*\\||[-*•]\\s+\\S|\\d+(?:\\.\\s+|\\)\\s*)\\S)")
    private val NO_TEXT = Regex("[^\\p{L}\\p{N}]+")
    private const val TELLING = 6

    /** At least two rows of a list or table. */
    fun isBody(text: String?): Boolean = text.orEmpty().lineSequence().filter { ROW.containsMatchIn(it) }.take(2).count() == 2

    fun merge(carried: String?, answer: String): String {
        if (!isBody(carried)) return answer
        val body = carried!!.trim()
        val lines = body.lines().map(::bare).filter { it.length >= TELLING }
        val said = bare(answer)
        // Half of it said again is all of it said again.
        val repeated = lines.count { it in said }
        return if (repeated * 2 >= lines.size) answer else body + "\n\n" + answer.trim()
    }

    private fun bare(s: String) = NO_TEXT.replace(s, "")
}
