package com.shlok.ezer.core.engine.safety.verify

import com.shlok.ezer.core.safety.verify.AnswerSource

/** Where an answer comes from, for the links below it. */
object AnswerSources {
    const val MAX = 6

    /** What holds a part of the answer, else what was read last. [media]: the pictures of each step. */
    fun of(ledger: EvidenceLedger, goal: String, answer: String, media: Map<Int, List<Int>>): List<AnswerSource> =
        ledger.supporting(goal, answer).ifEmpty { ledger.all.takeLast(1) }.takeLast(MAX)
            .map { AnswerSource(it.id, it.kind.wire, it.where, it.title, it.step, media[it.step].orEmpty(), it.source) }
}
