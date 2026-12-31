package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.decision.DecisionAnswer
import com.shlok.ezer.core.model.decision.DecisionChoice
import com.shlok.ezer.core.model.decision.DecisionConfig
import com.shlok.ezer.core.model.decision.DecisionError
import com.shlok.ezer.core.model.decision.DecisionQuestion
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Sends questions to a decision model. Somebody waits for the answer, so everything together has [TIME_MS], and nothing is asked twice
 * except with another key. Errors never hold text of the service or of the question.
 */
internal class DecisionLine(
    private val endpoint: String, private val model: String, http: OkHttpClient, private val keys: Keys, private val outside: Outside,
    private val onUsage: (Usage?, Int) -> Unit, private val login: Request.Builder.(String) -> Unit,
    /** Puts the state into the request, in the way of this service. */
    private val state: (JsonElement) -> Pair<String, JsonElement>, private val strict: Boolean,
) {
    // The question holds private things and the header a key. Neither goes on to wherever an answer points.
    private val line = MediaLine(http.newBuilder().followRedirects(false).followSslRedirects(false).build(), mapOf("Accept" to "application/json"), ServiceErrors(model), outside, login)

    suspend fun choose(given: JsonElement, instructions: String, options: Map<String, String>, applicability: String?): DecisionChoice {
        val questions = linkedMapOf<String, DecisionQuestion>(CHOICE to DecisionQuestion.Choice(instructions, options))
        applicability?.let { questions[FITS] = DecisionQuestion.Noul(it) }
        val answers = ask(given, questions)
        val choice = answers[CHOICE] as DecisionAnswer.Choice
        return DecisionChoice(choice.choice, choice.probabilities.getValue(choice.choice), (answers[FITS] as DecisionAnswer.Noul?)?.noul)
    }

    suspend fun ask(given: JsonElement, asked: Map<String, DecisionQuestion>): Map<String, DecisionAnswer> {
        val questions = DecisionQuestions(asked)
        val url = endpoint.trim().takeIf(DecisionConfig::isValidEndpoint)?.toHttpUrlOrNull() ?: throw DecisionError.InvalidRequest()
        val body = buildJsonObject {
            put("model", model)
            state(given).let { (name, value) -> put(name, value) }
            put("questions", questions.toJson())
        }
        val end = outside.elapsedMs() + TIME_MS
        var sent = 0
        var answered = false
        var usage: Usage? = null
        try {
            val root = changingKeys(keys.inOrder(), keys.ledger, mayRetry = { outside.elapsedMs() < end }) { key ->
                val seconds = ((end - outside.elapsedMs() + 999) / 1_000).toInt().coerceAtLeast(1)
                sent++
                line.send(MediaLine.Ask(url, MediaLine.body(body), timeoutSec = seconds), key, { failure(it.status) }) { response, _ ->
                    answered = true
                    response.rootUpTo(MediaLine.SMALL)
                }
                    .also { if (!key.isNullOrEmpty()) keys.ledger?.accepted(key) }
            }
            usage = root?.obj("usage")?.let { usageOf(it.count("total_input_tokens") ?: it.count("input_tokens"), it.count("total_output_tokens") ?: it.count("output_tokens"), null, null) }
            return questions.answers(root, strict)
        } catch (e: ModelError.IllegalHeader) {
            sent--
            throw e
        } catch (e: ModelError.Network) {
            if (neverSent(e)) sent--
            throw DecisionError.Network()
        } catch (e: ModelError.Proxy) {
            sent--
            throw DecisionError.Network()
        } finally {
            if (sent > 0) {
                quietly { onUsage(usage, sent) }
                countElsewhere(usage, sent, if (answered) TokenEstimate.of(body.toString()) else 0)
            }
        }
    }

    private fun failure(status: Int): Exception = when (status) {
        401, 403 -> ModelError.Auth()
        402 -> ModelError.QuotaExceeded()
        429 -> ModelError.RateLimited(null)
        else -> DecisionError.Http(status)
    }

    private companion object {
        const val TIME_MS = 10_000L
        const val CHOICE = "choice"
        const val FITS = "applicable"
    }
}
