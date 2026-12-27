package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.engine.run.record.RunEvent
import com.shlok.ezer.core.engine.safety.verify.Criteria
import com.shlok.ezer.core.engine.safety.verify.Evidence
import com.shlok.ezer.core.engine.safety.verify.EvidenceLedger
import com.shlok.ezer.core.engine.safety.verify.Grounding
import com.shlok.ezer.core.engine.safety.verify.Verdict
import com.shlok.ezer.core.engine.safety.verify.Verifier
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class ReviewFacts(
    val acted: Boolean,
    val outward: Boolean,
    val unreadChange: Boolean,
)

data class ReviewResult(
    val reviewed: Boolean,
    val verified: Boolean,
    val note: String? = null,
    val unconfirmed: List<String> = emptyList(),
)

object AnswerReview {
    suspend fun review(
        step: Int,
        goal: String,
        answer: String,
        facts: ReviewFacts,
        evidence: EvidenceLedger,
        verifier: Verifier?,
        emit: (RunEvent) -> Unit,
        clock: () -> Long = System::currentTimeMillis,
    ): ReviewResult {
        if (!facts.acted) {
            return ReviewResult(reviewed = false, verified = false)
        }

        val screens = evidence.all.map { it.text }
        val grounding = Grounding.check(goal, answer, screens)
        val unconfirmed = grounding.unmatched.map { it.text }
        val risky = facts.outward || facts.unreadChange

        if (grounding.claims.isNotEmpty() || facts.outward) {
            emit(RunEvent.AnswerCheck(clock(), step, grounding.claims.size, unconfirmed, facts.outward))
        }

        if (verifier == null || (!risky && unconfirmed.isEmpty())) {
            val verified = unconfirmed.isEmpty() && !facts.unreadChange
            return ReviewResult(
                reviewed = risky || unconfirmed.isNotEmpty(),
                verified = verified,
                unconfirmed = unconfirmed,
            )
        }

        val criteria = Criteria.of(goal, irreversible = facts.outward)
        val ev = Evidence(
            fresh = emptyList(),
            freshImage = null,
            ledger = evidence,
            actions = emptyList(),
            protected = false,
            nowMs = clock(),
        )
        val verification = verifier.verify(goal, criteria, answer, ev)
        emit(
            RunEvent.Verifier(
                atMs = clock(),
                verdict = verification.verdict.wire,
                detailJson = buildJsonObject { put("reason", verification.reason) }.toString(),
                step = step,
            ),
        )
        return when (verification.verdict) {
            Verdict.Pass -> ReviewResult(reviewed = true, verified = true, note = verification.reason, unconfirmed = unconfirmed)
            Verdict.Fail -> ReviewResult(reviewed = true, verified = false, note = verification.reason, unconfirmed = unconfirmed)
            Verdict.CannotVerify -> ReviewResult(reviewed = true, verified = false, note = verification.reason, unconfirmed = unconfirmed)
        }
    }
}
