package com.shlok.ezer.core.engine.safety.verify

import com.shlok.ezer.core.engine.model.ModelJson
import com.shlok.ezer.core.engine.model.ModelJson.field
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.safety.verify.Criteria
import com.shlok.ezer.core.safety.verify.CriterionCheck
import com.shlok.ezer.core.safety.verify.Verdict
import com.shlok.ezer.core.safety.verify.Verification
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.vision.ImageOps
import com.shlok.ezer.core.engine.screen.sight.ModelImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.LocalDate

/**
 * Asks a second model whether the goal was reached, and does not take its yes on trust: what the answer claims has to stand in something
 * that was read.
 */
class Verifier(private val textModel: ChatModel, private val visionModel: ChatModel?, private val ops: ImageOps? = null) {
    val wantsImage: Boolean get() = visionModel != null

    suspend fun verify(goal: String, criteria: Criteria, answer: String, evidence: Evidence, earlierGoals: List<String> = emptyList()): Verification {
        val chosen = evidence.ledger.forAnswer(goal, answer)
        val reads = evidence.sources(chosen)
        if (evidence.protected && reads.isEmpty()) return open("The result page is protected against screenshots, so it cannot be seen or verified")
        val image = if (evidence.protected || visionModel == null) null else evidence.freshImage
        val case = Case(goal, criteria, answer, earlierGoals, chosen, image)
        val reply = ask(case, evidence, EvidenceLedger.EXCERPT_CHARS)
            ?: ask(case, evidence.shortened(freshChars = 6_000, factChars = 3_000, lastActions = 10), EvidenceLedger.EXCERPT_CHARS / 2)
            ?: open("Verification timed out")
        return when {
            reply.verdict == Verdict.Fail && criteria.fallback && earlierGoals.isNotEmpty() -> reply.copy(verdict = Verdict.CannotVerify, reason = FOLLOW_UP_UNCLEAR)
            reply.verdict == Verdict.Fail -> reply.copy(reason = reply.reason.ifBlank { FAIL_WITHOUT_REASON })
            reply.verdict != Verdict.Pass || evidence.nothingRead && reply.checks.size >= criteria.items.size -> reply
            reply.checks.size < criteria.items.size -> reply.copy(verdict = Verdict.CannotVerify, reason = NOT_EVERY_CRITERION)
            else -> backstop(reply, goal, answer, reads, imageSent = image != null, evidence.today)
        }
    }

    private class Case(val goal: String, val criteria: Criteria, val answer: String, val earlierGoals: List<String>, val chosen: List<Observation>, val image: ByteArray?)

    /** Null when the model took too long. */
    private suspend fun ask(case: Case, evidence: Evidence, budget: Int): Verification? {
        val body = "Material to verify (JSON, fields described in the system prompt):\n" + material(case, evidence, budget)
        val message = Message(Role.User, listOfNotNull(Part.Text(body), case.image?.let { ModelImage.part(it, ops) }), Author.Ezer)
        val model = visionModel?.takeIf { case.image != null } ?: textModel
        return try {
            withTimeoutOrNull(timeoutMs(body.length, if (case.image != null) 1 else 0)) {
                ModelJson.completeParsed(model, PROMPT, listOf(message), ::parse) ?: open("The verifier's reply could not be parsed")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            open("Verifier error: ${e.message ?: e::class.simpleName}")
        }
    }

    private fun material(case: Case, e: Evidence, budget: Int): JsonObject = buildJsonObject {
        fun JsonObjectBuilder.texts(name: String, list: List<String>, always: Boolean = false) { if (always || list.isNotEmpty()) put(name, JsonArray(list.map(::JsonPrimitive))) }
        put("goal", case.goal)
        texts("earlierGoals", case.earlierGoals)
        texts("criteria", case.criteria.items, always = true)
        if (case.criteria.fallback) put("criteriaNote", "No separate criteria were listed; criteria is just the user's own words, so check against the user's goal")
        put("kind", case.criteria.kind)
        put("answer", case.answer)
        put("freshLook", if (e.nothingRead) NOTHING_READ else freshLook(case, e).ifBlank { if (e.protected) "(page is screenshot-protected, unreadable)" else "(no text read)" })
        put("ledger", JsonArray(excerpts(case.goal, case.answer, case.chosen, budget, e.today).map { o ->
            buildJsonObject {
                if (o.step > 0) put("step", o.step)
                put("kind", o.kind.wire)
                for ((name, value) in listOf("source" to o.source, "where" to o.where, "title" to o.title)) if (value != null) put(name, value)
                put("text", o.text)
            }
        }))
        texts("actions", e.actions, always = true)
        texts("takeovers", e.takeovers)
        texts("userFacts", e.userFacts)
    }

    private fun freshLook(case: Case, e: Evidence): String = e.freshText.let { text ->
        if (text.length <= FRESH_CHARS) text
        else EvidenceLedger.excerpt(text, Grounding.hitLines(case.goal, case.answer, text, e.today), context = 1, cap = FRESH_CHARS, withHead = true)
    }

    companion object {
        const val TIMEOUT_MS = 60_000L
        const val MAX_TIMEOUT_MS = 150_000L
        private const val IMAGE_MS = 20_000L
        private const val KILOBYTE_MS = 1_000L
        private const val FRESH_CHARS = 4_000

        /** Said to hold the answer when only the picture shows it. */
        const val IMAGE = "image"

        const val NOT_IN_READS = "The basis for the answer cannot be found in any screen, page or command output that was read"
        const val NOT_EVERY_CRITERION = "The verifier did not check every criterion one by one"
        const val FAIL_WITHOUT_REASON = "The verifier judged it not done but did not say which criterion failed"
        const val FOLLOW_UP_UNCLEAR = "This is a follow-up to earlier context with no specific criteria listed, so verification is inconclusive"
        const val NOTHING_READ = "This task did not open an app or read any material"
        const val TRUNCATED = "The answer relies on truncated on-screen text (ending in …), so only part was seen and it could not be fully verified"

        val PROMPT: String by lazy { Prompts.role("verifier") }

        fun timeoutMs(textChars: Int, images: Int): Long = (TIMEOUT_MS + images * IMAGE_MS + textChars / 1024 * KILOBYTE_MS).coerceAtMost(MAX_TIMEOUT_MS)

        private fun open(reason: String) = Verification(Verdict.CannotVerify, emptyList(), reason)

        /** The lines that matter with as much around them as [budget] allows. When even they are too long, each text gets the same share. */
        internal fun excerpts(goal: String, answer: String, chosen: List<Observation>, budget: Int, today: LocalDate? = null): List<Observation> {
            val hits = chosen.map { Grounding.hitLines(goal, answer, it.text, today) }
            fun cut(context: Int, cap: Int = Int.MAX_VALUE) = chosen.zip(hits) { o, lines -> o.copy(text = EvidenceLedger.excerpt(o.text, lines, context, cap)) }
            return (EvidenceLedger.EXCERPT_CONTEXT downTo 0).firstNotNullOfOrNull { context -> cut(context).takeIf { list -> list.sumOf { it.text.length } <= budget } }
                ?: cut(0, maxOf(EvidenceLedger.MIN_EXCERPT, budget / maxOf(1, chosen.size)))
        }

        /** Looks behind a yes. */
        internal fun backstop(v: Verification, goal: String, answer: String, screens: List<String>, imageSent: Boolean, today: LocalDate? = null): Verification {
            val held = Grounding.check(goal, answer, screens, today)
            val missing = held.unmatched.map { it.text }
            val proven = held.found ?: v.checks.any { c -> c.status == "met" && c.quote?.let { Grounding.quoteInReads(it, screens) } == true }
            // A name can stand in a picture without having been read. A quote needs at least something else that was.
            val inPicture = imageSent && held.unmatched.all { it.visualOnly } && (held.anchored || held.unmatched.none { it.kind == Grounding.Kind.Quote })
            return when {
                !proven && !inPicture -> v.copy(verdict = Verdict.CannotVerify, reason = NOT_IN_READS, notFound = missing)
                v.verdict == Verdict.Pass && Grounding.builtOnTruncated(answer, screens) ->
                    v.copy(verdict = Verdict.CannotVerify, reason = TRUNCATED, groundedBy = if (proven) v.groundedBy else IMAGE, notFound = if (proven) v.notFound else missing)
                proven -> v
                else -> v.copy(groundedBy = IMAGE, notFound = missing)
            }
        }

        private val VERDICTS = mapOf(
            "pass" to Verdict.Pass, "passed" to Verdict.Pass, "fail" to Verdict.Fail, "failed" to Verdict.Fail,
            "cannot_verify" to Verdict.CannotVerify, "cannotverify" to Verdict.CannotVerify, "unknown" to Verdict.CannotVerify,
        )
        private val STATUSES = setOf("met", "unmet", "unknown")

        /** Null without a verdict. A single criterion that is not met speaks louder than a "pass" above it. */
        internal fun parse(text: String): Verification? {
            val reply = ModelJson.firstObject(text) ?: return null
            fun JsonObject.word(vararg names: String) = (field(*names) as? JsonPrimitive)?.contentOrNull?.trim()
            val said = VERDICTS[reply.word("verdict", "result", "conclusion")?.lowercase()?.replace(Regex("[- ]"), "_")] ?: return null
            val checks = (reply.field("checks", "criteria_checks", "results") as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { c ->
                CriterionCheck(
                    criterion = c.word("criterion", "criteria", "item")?.ifEmpty { null } ?: return@mapNotNull null,
                    status = c.word("status", "state")?.lowercase()?.takeIf(STATUSES::contains) ?: "unknown",
                    quote = (c.field("quote", "evidence") as? JsonPrimitive)?.takeIf { it.isString }?.content?.ifBlank { null },
                )
            }
            val statuses = checks.map { it.status }
            val verdict = if ("unmet" in statuses) Verdict.Fail else if (said == Verdict.Pass && "unknown" in statuses) Verdict.CannotVerify else said
            return Verification(verdict, checks, reply.word("reason", "explanation").orEmpty())
        }
    }
}
