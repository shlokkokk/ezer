package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.decision.DecisionAnswer
import com.shlok.ezer.core.model.decision.DecisionError
import com.shlok.ezer.core.model.decision.DecisionQuestion
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.math.abs

/** The questions for a decision model: checked before they are asked, and so are the answers before anybody acts on them. */
internal class DecisionQuestions(private val all: Map<String, DecisionQuestion>) {
    init {
        val good = all.size in 1..MAX_QUESTIONS && all.all { (id, question) -> id.isNotBlank() && question.instructions.isNotBlank() && complete(question) }
        if (!good) throw DecisionError.InvalidRequest()
    }

    private fun complete(question: DecisionQuestion): Boolean = when (question) {
        is DecisionQuestion.Noul -> true
        is DecisionQuestion.Choice -> question.criteria.size in 1..MAX_OPTIONS && question.criteria.all { (id, text) -> id.isNotBlank() && text.isNotBlank() }
        is DecisionQuestion.Score -> question.levels.size in 1..MAX_OPTIONS && question.levels.none { it.isBlank() } && question.levels.distinct().size == question.levels.size
    }

    fun toJson(): JsonObject = buildJsonObject {
        for ((id, question) in all) putJsonObject(id) {
            put("type", type(question))
            put("instructions", question.instructions)
            when (question) {
                is DecisionQuestion.Noul -> Unit
                is DecisionQuestion.Choice -> putJsonObject("criteria") { question.criteria.forEach { (option, text) -> put(option, text) } }
                is DecisionQuestion.Score -> putJsonArray("levels") { question.levels.forEach { addJsonObject { put("label", it) } } }
            }
        }
    }

    private fun type(question: DecisionQuestion) = when (question) {
        is DecisionQuestion.Noul -> "noul"
        is DecisionQuestion.Choice -> "choice"
        is DecisionQuestion.Score -> "score"
    }

    /** Every question needs a valid answer. [strict] also wants a valid confidence, which nobody uses to act. */
    fun answers(root: JsonObject?, strict: Boolean): Map<String, DecisionAnswer> {
        val given = root?.obj("answers") ?: bad()
        return all.mapValues { (id, question) ->
            val answer = given.obj(id)?.takeIf { it.str("type") == type(question) } ?: bad()
            val confidence = answer.share("confidence") ?: if (strict && "confidence" in answer) bad() else null
            when (question) {
                is DecisionQuestion.Noul -> DecisionAnswer.Noul(answer.share("noul") ?: bad(), confidence)
                is DecisionQuestion.Choice -> chosen(answer, "choice", question.criteria.keys).let { (choice, shares) -> DecisionAnswer.Choice(choice, shares, confidence) }
                is DecisionQuestion.Score -> chosen(answer, "score", question.levels.toSet()).let { (score, shares) -> DecisionAnswer.Score(score, shares, confidence) }
            }
        }
    }

    /** All options with their shares, which make up one whole, and the largest is the chosen one. */
    private fun chosen(answer: JsonObject, name: String, options: Set<String>): Pair<String, Map<String, Double>> {
        val choice = answer.str(name) ?: bad()
        val shares = answer.obj("probabilities")?.takeIf { it.keys == options } ?: bad()
        val all = options.associateWith { shares.share(it) ?: bad() }
        val largest = all[choice] ?: bad()
        if (abs(all.values.sum() - 1) > TOLERANCE || all.values.any { it > largest }) bad()
        return choice to all
    }

    private fun JsonObject.share(key: String): Double? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it in 0.0..1.0 }

    private fun bad(): Nothing = throw DecisionError.InvalidResponse()

    companion object {
        private const val MAX_OPTIONS = 255
        private const val MAX_QUESTIONS = 1_000
        private const val TOLERANCE = 0.01
    }
}
