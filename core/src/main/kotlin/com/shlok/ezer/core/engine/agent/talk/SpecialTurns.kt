package com.shlok.ezer.core.engine.agent.talk

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.screen.observation.Untrusted

/** Turns the front desk wrote and no task. The words are saved with the turns. */
object DeskTurn {
    const val STATUS = "desk"
    const val REPORT_STATUS = "desk_report"
    const val RUN_PREFIX = "desk:"

    fun isDesk(t: Turn): Boolean = when (t.status) { STATUS, REPORT_STATUS -> true; else -> false }

    /** Why the desk could not answer. */
    fun failure(t: Turn): String? = if (t.status == STATUS) t.note else null
}

/** Turns that came from a notification: written by somebody else, and to be read with that in mind. */
object NoticeTurn {
    const val RUN_PREFIX = "notice:"
    private val FENCE = Regex("<\\s*/?\\s*untrusted", RegexOption.IGNORE_CASE)

    fun isNotice(t: Turn): Boolean = t.runId.orEmpty().startsWith(RUN_PREFIX)
    fun tainted(turns: List<Turn>): Boolean = turns.any { isNotice(it) }

    /** Fenced off, and without a fence of its own that would let it out. */
    fun untrusted(text: String): String = Untrusted.wrap(FENCE.replace(text, "(untrusted"))
}
