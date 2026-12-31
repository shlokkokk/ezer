package com.shlok.ezer.core.engine.agent.loop

import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.engine.safety.verify.AnswerSources
import com.shlok.ezer.core.engine.safety.verify.Grounding
import com.shlok.ezer.core.engine.safety.verify.Verifier
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.safety.verify.AnswerSource
import com.shlok.ezer.core.safety.verify.Criteria
import com.shlok.ezer.core.safety.verify.Verdict
import com.shlok.ezer.core.safety.verify.Verification
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** [acted]: the task did something at all. [outward]: something left the phone. [unreadChange]: it changed something and has not looked at it since. */
internal data class ReviewFacts(val acted: Boolean, val outward: Boolean, val unreadChange: Boolean)

/** Checks an answer against what the task has read before the user gets it. Numbers and names are looked up here; a model is asked only where that is not enough. */
internal class AnswerReview(private val tools: ToolDispatcher, private val verifier: Verifier?, private val emit: (RunEvent) -> Unit, private val now: () -> Long) {
    /** [gaps]: what was found nowhere. [objections]: what the model that checked has against it. */
    class Review(
        val gaps: List<String> = emptyList(), val objections: List<String> = emptyList(), val sources: List<AnswerSource> = emptyList(),
        val reviewed: Boolean = true, val verified: Boolean = true, val note: String? = null, val verdict: Verdict? = null,
    ) {
        val unconfirmed: List<String> get() = (gaps + objections).distinct()
    }

    suspend fun sourcesOnly(goal: String, answer: String, media: Map<Int, List<Int>>): List<AnswerSource> =
        AnswerSources.of(tools.evidence(fresh = false).ledger, goal, answer, media)

    suspend fun review(goal: String, answer: String, step: Int, facts: ReviewFacts, earlierGoals: List<String>, media: Map<Int, List<Int>>, verifying: () -> Unit): Review {
        if (!facts.acted) return Review(reviewed = false, verified = false)
        val read = tools.evidence(fresh = false)
        val sources = AnswerSources.of(read.ledger, goal, answer, media)
        val found = Grounding.check(goal, answer, read.sources(read.ledger.forAnswer(goal, answer)), read.today)
        val gaps = found.unmatched.map { it.text }.distinct()
        val risky = facts.outward || facts.unreadChange
        emit(RunEvent.AnswerCheck(now(), step, found.claims.size, gaps.map { RunEvent.clip(Redactor.text(it)) }, risky))

        val proven = found.claims.isNotEmpty() && gaps.isEmpty()
        if (verifier == null || (gaps.isEmpty() && !risky)) return Review(gaps, sources = sources, reviewed = proven || gaps.isNotEmpty(), verified = proven)
        verifying()
        val said = verifier.verify(goal, Criteria.of(goal, facts.outward), answer, tools.evidence(withImage = verifier.wantsImage), earlierGoals)
        emit(RunEvent.Verifier(now(), said.verdict.wire, RunEvent.clip(Redactor.text(asJson(said).toString())), step))
        return when (said.verdict) {
            Verdict.Pass -> Review(sources = sources, verdict = said.verdict)
            Verdict.Fail -> Review(gaps, listOf(said.reason).filter(String::isNotBlank), sources, verified = false, verdict = said.verdict)
            Verdict.CannotVerify -> Review((gaps + said.notFound).distinct(), sources = sources, verified = false, note = said.reason, verdict = said.verdict)
        }
    }

    private fun asJson(v: Verification) = buildJsonObject {
        put("reason", v.reason)
        v.groundedBy?.let { put("groundedBy", it) }
        if (v.notFound.isNotEmpty()) put("notFound", JsonArray(v.notFound.map(::JsonPrimitive)))
        put("checks", JsonArray(v.checks.map { c -> buildJsonObject { put("criterion", c.criterion); put("status", c.status); c.quote?.let { put("quote", it) } } }))
    }
}
