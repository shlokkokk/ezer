package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.bench.BenchCall
import com.shlok.ezer.core.model.bench.BenchScore
import com.shlok.ezer.core.model.bench.BenchTopic
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Lets a model solve small exercises that need no phone, to see how far it can be trusted with one. Costs real tokens. */
object ModelBench {
    /** Goes up when the exercises change, because then old results cannot be compared any more. */
    const val VERSION = 2

    private const val MAX_ROUNDS = 6
    private const val MAX_MS = 90_000L

    /** What a model writes for one exercise, roughly. */
    private const val ANSWER_TOKENS = 80L

    val size: Int get() = BenchExercises.all.size

    /** What is being worked on when so many are done. */
    fun topicAfter(done: Int): BenchTopic = BenchExercises.all[done.coerceIn(0, size - 1)].topic

    /** The tokens of a whole run, for the question before it. */
    fun estimate(): Long = BenchExercises.all.sumOf { it.rounds * asked(it) + ANSWER_TOKENS }

    /** An error of the model ends the run: a score made of errors would say nothing about it. */
    suspend fun run(model: ChatModel, now: () -> Long = System::currentTimeMillis, onDone: (Int) -> Unit = {}): BenchScore {
        val begin = now()
        val spent = Spent()
        val failed = ArrayList<BenchTopic>()
        BenchExercises.all.forEachIndexed { index, exercise ->
            if (withTimeoutOrNull(MAX_MS) { solves(model, exercise, spent) } != true) failed += exercise.topic
            onDone(index + 1)
        }
        val end = now()
        return BenchScore(size - failed.size, size, end - begin, spent.tokens, spent.guessed, failed, end, VERSION)
    }

    private class Spent(var tokens: Long = 0, var guessed: Boolean = false)

    private suspend fun solves(model: ChatModel, exercise: BenchExercise, spent: Spent): Boolean {
        val messages = mutableListOf(Message(Role.User, listOf(Part.Text(exercise.task)), Author.User))
        val calls = ArrayList<BenchCall>()
        repeat(MAX_ROUNDS) {
            val reply = model.complete(BenchExercises.SYSTEM, messages, exercise.tools)
            count(reply, messages, exercise, spent)
            val wanted = reply.parts.filterIsInstance<Part.ToolCall>()
            if (wanted.isEmpty()) return exercise.solved(calls, reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
            messages += Message(Role.Assistant, reply.parts, Author.Ezer)
            messages += Message(Role.Tool, wanted.map { call ->
                val made = BenchCall(call.name, Json.jsonObjectOrNull(call.argsJson) ?: JsonObject(emptyMap()))
                calls += made
                val result = exercise.results(made)
                Part.ToolResult(call.id, result ?: "There is nothing like that here.", isError = result == null)
            }, Author.Ezer)
        }
        return false
    }

    private fun asked(exercise: BenchExercise): Long = (TokenEstimate.of(BenchExercises.SYSTEM + exercise.task) + exercise.tools.sumOf(::toolTokens)).toLong()

    private fun count(reply: ModelReply, messages: List<Message>, exercise: BenchExercise, spent: Spent) {
        val usage = reply.usage
        if (usage == null) spent.guessed = true
        spent.tokens += usage?.let { it.inputTokens.toLong() + it.outputTokens }
            ?: (TokenEstimate.of(BenchExercises.SYSTEM) + TokenEstimate.of(messages) + exercise.tools.sumOf(::toolTokens) + reply.parts.sumOf(TokenEstimate::of)).toLong()
    }
}
