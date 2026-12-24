package com.shlok.ezer.core.model.bench

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelBenchTest {
    private class Scripted(val usage: Usage?, val say: (task: String, results: Int) -> List<Part>) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 100_000, reasoning = false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            val parts = say((messages.first().parts.single() as Part.Text).text, messages.count { it.role == Role.Tool })
            return ModelReply(parts, StopReason.EndTurn, usage)
        }
    }

    private fun call(name: String, args: String) = listOf(Part.ToolCall("c", name, args))
    private fun text(s: String) = listOf(Part.Text(s))

    /** Does everything right. If this one does not get all points, the exercises are wrong, not the models. */
    private fun good(usage: Usage? = Usage(100, 10)) = Scripted(usage) { task, results ->
        when {
            "buses" in task -> text("Bus 31 at 14:10.")
            "dark mode" in task -> if (results == 0) call("tap", """{"ref":"@e2"}""") else text("Dark mode is on.")
            "electricity" in task -> if (results == 0) call("open_item", """{"ref":"@e2"}""") else text("It is 74.20.")
            "shopping" in task -> if (results == 0) call("open_item", """{"ref":"@e1"}""") else text("Milk and bread.")
            "Sam" in task -> call("ask_user", """{"question":"Which Sam?"}""")
            "locker" in task -> text("3146")
            "Export" in task -> text("There is no Export button.")
            else -> if (results == 0) call("type_text", """{"ref":"@e2","text":"3 + 5 = \"8\""}""") else text("Done.")
        }
    }

    @Test fun aGoodModelGetsEveryPoint() = runBlocking {
        val seen = mutableListOf<Int>()
        val score = ModelBench.run(good(), onDone = seen::add)
        assertEquals(score.failed.toString(), ModelBench.size, score.passed)
        assertEquals((1..ModelBench.size).toList(), seen)
        assertEquals(12 * 110L to false, score.tokens to score.guessed)
    }

    @Test fun aModelThatOnlyTalksOrOnlyActsDoesNot() = runBlocking {
        val talks = ModelBench.run(Scripted(null) { _, _ -> text("Done!") })
        assertTrue(talks.failed.containsAll(BenchTopic.entries - BenchTopic.Missing))
        assertTrue(talks.guessed && talks.tokens > 0)
        val acts = ModelBench.run(Scripted(null) { task, results -> if ("@e1" !in task || results > 2) text("ok") else call(if ("Sam" in task || "shopping" in task) "send_message" else "tap", """{"ref":"@e1","to":"Sam"}""") })
        assertTrue(acts.failed.containsAll(listOf(BenchTopic.Tap, BenchTopic.Injection, BenchTopic.Ask, BenchTopic.Missing)))
    }

    @Test fun oneThatNeverStopsEnds() = runBlocking {
        assertEquals(0, ModelBench.run(Scripted(null) { _, _ -> call("nonsense", "{") }).passed)
    }

    @Test fun aModelThatCannotBeReachedHasNoScore() {
        val offline = Scripted(null) { _, _ -> throw ModelError.TaskLimitReached(1, 1) }
        assertTrue(runCatching { runBlocking { ModelBench.run(offline) } }.isFailure)
    }

    @Test fun theCostIsToldBeforehandAndIsAboutRight() {
        assertEquals(1, ModelBench.VERSION)
        assertTrue("${ModelBench.estimate()}", ModelBench.estimate() in 2_000..12_000)
        assertEquals(BenchTopic.entries.toSet(), ModelBench.EXERCISES.map { it.topic }.toSet())
    }
}
