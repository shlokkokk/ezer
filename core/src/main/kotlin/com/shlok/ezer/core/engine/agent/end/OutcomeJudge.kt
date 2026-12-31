package com.shlok.ezer.core.engine.agent.end

import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.context.Conversation
import com.shlok.ezer.core.engine.agent.context.jsonObjectIn
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.run.record.RunEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

data class JudgedOutcome(val outcome: RunOutcome, val reason: String = "", val model: String? = null) {
    fun event(atMs: Long) = RunEvent.OutcomeJudged(atMs, outcome.wire, RunEvent.clip(Redactor.text(reason)), model)
}

/** Asks a model whether an answer says that the task is done: a task may end well and still not have done what it was for. */
class OutcomeJudge(judge: ChatModel, fallback: ChatModel? = null, private val timeoutMs: Long = DEFAULT_TIMEOUT_MS) {
    private val models = listOfNotNull(judge, fallback).distinct()

    suspend fun judge(goal: String, answer: String, priorTurns: List<Turn> = emptyList()): JudgedOutcome {
        val before = Conversation.context(priorTurns, maxTurns = 2, maxTokens = 800)?.let(::textOf)
        fun part(tag: String, text: String) = "<$tag>\n${text.replace(FENCE, "")}\n</$tag>"
        val ask = listOfNotNull(before, part("request", goal), part("reply", answer)).joinToString("\n\n")
        for (model in models) ask(model, ask)?.let { return it.copy(model = model.name.ifBlank { null }) }
        return JudgedOutcome(RunOutcome.Unknown)
    }

    private suspend fun ask(model: ChatModel, text: String): JudgedOutcome? = try {
        withTimeoutOrNull(timeoutMs) {
            val reply = model.complete(Prompts.role("outcome_judge"), listOf(Message(Role.User, listOf(Part.Text(text)), Author.User)), emptyList())
            parse(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun textOf(m: Message) = m.parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000L
        private const val MAX_BRACES = 40
        private val FENCE = Regex("</?\\s*(?:request|reply)\\s*>", RegexOption.IGNORE_CASE)

        /** The last judgement in [raw]: models like to think aloud before it. */
        fun parse(raw: String): JudgedOutcome? {
            // A long answer full of braces is not looked through for ever.
            val opens = raw.indices.filter { raw[it] == '{' }.takeLast(MAX_BRACES).asReversed()
            val closes = raw.indices.filter { raw[it] == '}' }.takeLast(MAX_BRACES).asReversed()
            return closes.firstNotNullOfOrNull { end -> opens.filter { it < end }.firstNotNullOfOrNull { read(raw.substring(it, end + 1)) } }
        }

        private fun read(json: String): JudgedOutcome? {
            val o = jsonObjectIn(json) ?: return null
            fun text(name: String) = (o[name] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val outcome = RunOutcome.ofWire(text("outcome").lowercase())
            return if (outcome == null || outcome == RunOutcome.Unknown || outcome == RunOutcome.Preview) null else JudgedOutcome(outcome, text("reason"))
        }
    }
}
