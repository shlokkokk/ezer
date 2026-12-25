package com.shlok.ezer.core.engine.model

/** Looks at a finished answer: does it hold tool calls that nobody could run? */
object WrittenText {
    /** The names of all complete calls that stand in [answer] outside of code, also of tools that do not exist. */
    fun callsIn(answer: String): List<String> = WrittenCalls(null) {}.apply { add(answer); end() }.calls.map { it.name }

    /** [answer] with a blank in place of all code. Code is a quote. */
    fun withoutCode(answer: String): String {
        val marks = CodeMarks(answer)
        val out = StringBuilder()
        var at = 0
        while (at < answer.length) {
            val tick = answer[at] == '`' || answer[at] == '~'
            val to = if (tick) marks.advance(at, ended = true)!! else at + 1
            val before = marks.inside
            marks.passed(at, to)
            if (tick) marks.settle(to)
            if (before || marks.inside) out.append(' ') else out.append(answer, at, to)
            at = to
        }
        return out.toString()
    }
}
