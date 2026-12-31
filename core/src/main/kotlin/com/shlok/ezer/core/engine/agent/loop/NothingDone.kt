package com.shlok.ezer.core.engine.agent.loop

/**
 * Notices an answer that comes although nothing was done. A small model sometimes writes "calling them now" and calls nothing,
 * and without this the task counts as done.
 */
internal object NothingDone {
    private const val POLITE = "(?:(?:please|hey|ok|okay|now|just|then|can you|could you|will you|would you|i want you to|i need you to|go and)\\W+)*"

    /** Asks for something outside of the answer. What only has to be written, like "text ideas" or "send me a quote", is not meant. */
    private val ACT = Regex(
        "^\\W*$POLITE(?:" +
            "(?:call|dial|ring|phone|whatsapp|send|reply to|text|message|email)(?!\\W+(?:me|us|ideas?|templates?|drafts?|about|for|of|to emojis?|scripts?|cent(?:er|re)s?)\\b)" +
            "|open|launch|install|uninstall|(?:turn|switch) (?:on|off))\\b(?=\\W+\\w)" +
            "|^\\W*${POLITE}set (?:an?|the|my) (?:\\w+ ){0,3}(?:alarm|timer)\\b",
        RegexOption.IGNORE_CASE,
    )

    fun asksForAct(words: String): Boolean = ACT.containsMatchIn(words)

    /**
     * Whether the model is asked once if it forgot to act. [open]: it named goals itself and has not confirmed them. [sentToWork]: the task comes from
     * where talk is already sorted out, like a schedule or the front desk, so there should be something to do. [lookedUp]: it read what is known already.
     */
    fun suspicious(words: String, open: Boolean, sentToWork: Boolean, lookedUp: Boolean): Boolean = open || asksForAct(words) || (sentToWork && !lookedUp)
}
