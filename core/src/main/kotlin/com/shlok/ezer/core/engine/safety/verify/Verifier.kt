package com.shlok.ezer.core.engine.safety.verify

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import java.util.Base64
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.vision.ImageOps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class Verdict(val wire: String) {
    Pass("pass"),
    Fail("fail"),
    CannotVerify("cannot_verify"),
}

data class Criteria(val items: List<String>, val kind: String, val fallback: Boolean) {
    companion object {
        fun of(goal: String, irreversible: Boolean): Criteria =
            Criteria(
                items = listOf(goal.trim().ifEmpty { "task completed" }),
                kind = if (irreversible) "irreversible" else "read",
                fallback = true,
            )
    }
}

data class CriterionCheck(val criterion: String, val status: String, val quote: String?)

data class Verification(
    val verdict: Verdict,
    val checks: List<CriterionCheck>,
    val reason: String,
    val groundedBy: String? = null,
    val notFound: List<String> = emptyList(),
) {
    val unmet: List<String> get() = checks.filter { it.status == "unmet" }.map { it.criterion }
}

class Evidence(
    val fresh: List<Observation>,
    val freshImage: ByteArray?,
    val ledger: EvidenceLedger,
    val actions: List<String>,
    val protected: Boolean,
    val appOpened: Boolean = true,
    val takeovers: List<String> = emptyList(),
    val userFacts: List<String> = emptyList(),
    val nowMs: Long = System.currentTimeMillis(),
    val zone: ZoneId = ZoneId.systemDefault(),
) {
    val today: LocalDate get() = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val freshText: String get() = fresh.joinToString("\n") { it.text }
    val nothingRead: Boolean get() = fresh.all { it.text.isBlank() } && ledger.isEmpty

    fun read(vararg kinds: ObsKind): List<String> {
        val kindSet = if (kinds.isEmpty()) null else kinds.toSet()
        return (fresh + ledger.all)
            .filter { kindSet == null || it.kind in kindSet }
            .map { it.text }
    }

    fun sources(chosen: List<Observation>): List<String> = chosen.map { it.text }
}

/**
 * Checks an agent's final answer against observations actually read (section 4.8, 5, 6.5).
 * Any error, timeout, or unparseable reply yields [Verdict.CannotVerify], never [Verdict.Pass].
 */
class Verifier(
    private val textModel: ChatModel,
    private val visionModel: ChatModel? = null,
    private val ops: ImageOps? = null,
) {
    val wantsImage: Boolean get() = visionModel != null

    suspend fun verify(
        goal: String,
        criteria: Criteria,
        answer: String,
        evidence: Evidence,
        earlierGoals: List<String> = emptyList(),
    ): Verification {
        if (evidence.protected && evidence.nothingRead) {
            return Verification(Verdict.CannotVerify, emptyList(), NOTHING_READ)
        }
        val model = visionModel ?: textModel
        val chosen = evidence.ledger.forAnswer(goal, answer)
        val image = if (visionModel != null) evidence.freshImage?.let { img -> ops?.toJpeg(img) ?: img } else null

        val first = ask(
            model, goal, criteria, answer, evidence, earlierGoals,
            maxChars = EvidenceLedger.EXCERPT_CHARS,
            chosen = chosen,
            image = image,
        )
        if (first is Asked.Done) return first.v
        if (first is Asked.Failed) {
            return Verification(Verdict.CannotVerify, emptyList(), first.reason)
        }
        // Retry once with reduced payload after timeout.
        val retry = ask(
            model, goal, criteria, answer, evidence, earlierGoals,
            maxChars = 3_000,
            chosen = chosen,
            image = image,
            compact = true,
        )
        return when (retry) {
            is Asked.Done -> retry.v
            is Asked.Failed -> Verification(Verdict.CannotVerify, emptyList(), retry.reason)
            Asked.TimedOut -> Verification(Verdict.CannotVerify, emptyList(), "Verification timed out.")
        }
    }

    private sealed interface Asked {
        data class Done(val v: Verification) : Asked
        data class Failed(val reason: String) : Asked
        data object TimedOut : Asked
    }

    private suspend fun ask(
        model: ChatModel,
        goal: String,
        criteria: Criteria,
        answer: String,
        evidence: Evidence,
        earlierGoals: List<String>,
        maxChars: Int,
        chosen: List<Observation>,
        image: ByteArray?,
        compact: Boolean = false,
    ): Asked {
        val excerpts = Companion.excerpts(goal, answer, chosen, maxChars, evidence.today)
        val freshCap = if (compact) 6_000 else 12_000
        val factCap = if (compact) 3_000 else 6_000
        val actions = if (compact) evidence.actions.takeLast(10) else evidence.actions
        val payload = buildJsonObject {
            put("goal", goal)
            put("earlierGoals", buildJsonArray { earlierGoals.forEach { add(JsonPrimitive(it)) } })
            put("criteria", buildJsonArray { criteria.items.forEach { add(JsonPrimitive(it)) } })
            put("criteriaNote", if (criteria.fallback) "fallback" else "explicit")
            put("kind", criteria.kind)
            put("answer", answer)
            put("freshLook", evidence.freshText.take(freshCap))
            put(
                "ledger",
                buildJsonArray {
                    for (o in excerpts) {
                        add(
                            buildJsonObject {
                                put("step", o.step)
                                put("kind", o.kind.wire)
                                put("source", o.source ?: "")
                                put("where", o.where ?: "")
                                put("title", o.title ?: "")
                                put("text", o.text)
                            },
                        )
                    }
                },
            )
            put("actions", buildJsonArray { actions.forEach { add(JsonPrimitive(it)) } })
            put("takeovers", buildJsonArray { evidence.takeovers.forEach { add(JsonPrimitive(it)) } })
            put("userFacts", buildJsonArray { evidence.userFacts.forEach { add(JsonPrimitive(it.take(factCap))) } })
        }
        val text = payload.toString()
        val parts = mutableListOf<Part>(Part.Text(text))
        if (image != null) parts.add(Part.Image(Base64.getEncoder().encodeToString(image), "image/jpeg"))
        val timeout = timeoutMs(text.length, if (image != null) 1 else 0)
        return try {
            val reply = withTimeoutOrNull(timeout) {
                model.complete(PROMPT, listOf(Message(Role.User, parts, Author.User)), emptyList())
            } ?: return Asked.TimedOut
            val raw = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
            val parsed = Companion.parse(raw) ?: return Asked.Failed("Unreadable verifier response.")
            val reads = evidence.read()
            val final = Companion.backstop(parsed, goal, answer, reads, image != null, evidence.today)
            Asked.Done(final)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Asked.Failed(t.message ?: t::class.simpleName.orEmpty())
        }
    }

    companion object {
        const val TIMEOUT_MS: Long = 60_000L
        const val MAX_TIMEOUT_MS: Long = 150_000L
        const val IMAGE: String = "image"

        const val NOT_IN_READS: String = "Answer mentions values not found in what was read."
        const val NOT_EVERY_CRITERION: String = "Not every criterion was checked."
        const val FAIL_WITHOUT_REASON: String = "Failed without a clear reason."
        const val FOLLOW_UP_UNCLEAR: String = "Follow-up result could not be verified."
        const val NOTHING_READ: String = "Nothing was read from the protected screen."
        const val TRUNCATED: String = "Supporting text was truncated."

        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
        private val STATUSES = setOf("met", "unmet", "unknown")

        val PROMPT: String by lazy { Prompts.role("verifier") }

        fun timeoutMs(textChars: Int, images: Int): Long {
            val base = TIMEOUT_MS + (if (images > 0) 20_000L else 0L) + (textChars / 1024) * 1_000L
            return base.coerceAtMost(MAX_TIMEOUT_MS)
        }

        fun excerpts(
            goal: String,
            answer: String,
            chosen: List<Observation>,
            maxChars: Int = EvidenceLedger.EXCERPT_CHARS,
            today: LocalDate? = null,
        ): List<Observation> {
            if (chosen.isEmpty()) return emptyList()
            val perItem = (maxChars / chosen.size).coerceAtLeast(EvidenceLedger.MIN_EXCERPT)
            var budget = maxChars
            val out = mutableListOf<Observation>()
            for (o in chosen) {
                if (budget <= 0) break
                val hits = Grounding.hitLines(o.text, goal, answer, today)
                val limit = perItem.coerceAtMost(budget)
                val snippet = EvidenceLedger.excerpt(o.text, hits, maxChars = limit)
                out.add(o.copy(text = snippet))
                budget -= snippet.length
            }
            return out
        }

        fun backstop(
            v: Verification,
            goal: String,
            answer: String,
            reads: List<String>,
            hasImage: Boolean = false,
            today: LocalDate? = null,
        ): Verification {
            var verdict = v.verdict
            var reason = v.reason
            var notFound = v.notFound

            if (v.checks.any { it.status == "unmet" }) {
                verdict = Verdict.Fail
                if (reason.isBlank()) reason = FAIL_WITHOUT_REASON
            } else if (verdict == Verdict.Pass) {
                if (v.checks.isEmpty() || v.checks.any { it.status == "unknown" }) {
                    verdict = Verdict.CannotVerify
                    reason = NOT_EVERY_CRITERION
                } else {
                    val g = Grounding.check(goal, answer, reads, today)
                    val missing = g.unmatched.filterNot { hasImage && it.visualOnly }
                    if (missing.isNotEmpty()) {
                        verdict = Verdict.CannotVerify
                        reason = NOT_IN_READS
                        notFound = missing.map { it.text }
                    } else if (Grounding.builtOnTruncated(answer, reads)) {
                        verdict = Verdict.CannotVerify
                        reason = TRUNCATED
                    }
                }
            }
            return v.copy(verdict = verdict, reason = reason, notFound = notFound)
        }

        fun parse(raw: String): Verification? {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            val obj = runCatching { JSON.parseToJsonElement(raw.substring(start, end + 1)) as? JsonObject }.getOrNull()
                ?: return null
            val verdictRaw = str(obj, "verdict", "result", "conclusion")?.lowercase() ?: return null
            val verdict = when (verdictRaw) {
                "pass", "passed", "true" -> Verdict.Pass
                "fail", "failed", "false" -> Verdict.Fail
                "cannot_verify", "cannotverify", "unknown", "unclear" -> Verdict.CannotVerify
                else -> return null
            }
            val checksArr = (obj["checks"] ?: obj["criteria_checks"] ?: obj["results"]) as? JsonArray
            val checks = checksArr?.mapNotNull { el ->
                val co = el as? JsonObject ?: return@mapNotNull null
                val crit = str(co, "criterion", "criteria", "item") ?: return@mapNotNull null
                val st = str(co, "status", "state")?.lowercase()?.takeIf { it in STATUSES } ?: "unknown"
                val quote = str(co, "quote", "evidence")
                CriterionCheck(crit, st, quote)
            }.orEmpty()
            val reason = str(obj, "reason", "explanation").orEmpty()
            return Verification(verdict, checks, reason)
        }

        private fun str(obj: JsonObject, vararg keys: String): String? {
            for (k in keys) {
                val v = (obj[k] as? JsonPrimitive)?.contentOrNull
                if (v != null) return v
            }
            return null
        }
    }
}
