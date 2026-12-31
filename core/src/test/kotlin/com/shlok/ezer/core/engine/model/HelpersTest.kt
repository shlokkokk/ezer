package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.bench.BenchTopic
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HelpersTest {
    private val face = "\uD83D\uDE00"

    @Test fun `no cut goes through a letter`() {
        val text = "a${face}b"
        assertEquals(listOf("", "a", "a", "a$face", text, text), (0..5).map(text::takeWhole))
        assertEquals(listOf("", "b", "b", "${face}b", text, text), (0..5).map(text::takeLastWhole))
        assertEquals("", text.takeWhole(-1))
        assertEquals(text, text.takeWhole(Int.MAX_VALUE))
        assertEquals(text, text.takeLastWhole(Int.MAX_VALUE))
        assertEquals(1, text.wholeEnd(0, 2))
        assertEquals(text.length, text.wholeEnd(3, Int.MAX_VALUE))
    }

    @Test fun `the guess of tokens`() {
        assertEquals(0, TokenEstimate.of(""))
        assertEquals(1, TokenEstimate.of("abcd"))
        assertEquals(2, TokenEstimate.of("abcde"))
        assertEquals(3, TokenEstimate.of("\u4E2D\u6587\u5B57\u4E2D"))
        assertEquals(1_000, TokenEstimate.image(0, 5))
        assertEquals(1.0, TokenEstimate.calibrated(null, 0, 5), 0.0)
        assertEquals(3.0, TokenEstimate.calibrated(null, 1, 500), 0.0)
        assertEquals(1.3, TokenEstimate.calibrated(1.0, 10, 20), 1e-9)
        for (max in 0..40) {
            val cut = TokenEstimate.clip("hello $face ".repeat(20), max)
            assertTrue("$max", TokenEstimate.of(cut) <= max)
            assertFalse(cut.dropLast(1).lastOrNull()?.isHighSurrogate() == true)
        }
        assertEquals("short", TokenEstimate.clip("short", 2))
    }

    @Test fun `7_70 a name is taken whole or not at all`() {
        assertEquals("Buy milk", ModelName.accept("\n## \"Buy milk.\"\nmore", ModelName.Title))
        assertEquals("Buy milk", ModelName.accept("Title: Buy milk", ModelName.Title))
        assertEquals("The capital is Canberra", ModelName.accept("The capital is **Canberra**.", ModelName.Title))
        assertEquals("Fix build.gradle", ModelName.accept("Fix `build.gradle`", ModelName.Title))
        assertEquals("Read the guide", ModelName.accept("Read [the guide](https://example.com/a)", ModelName.Title))
        assertEquals("2 * 3 = 6", ModelName.accept("2 * 3 = 6", ModelName.Title))
        assertNull(ModelName.accept("x".repeat(41), ModelName.Title))
        assertEquals("x".repeat(40), ModelName.accept("x".repeat(40), ModelName.Title))
        assertNull(ModelName.accept("\u4E2D".repeat(17), ModelName.Title))
        for (nothing in listOf(null, "", " \n ", "***")) assertNull(ModelName.accept(nothing, ModelName.Title))
    }

    @Test fun `limits of a reply`() {
        assertEquals(32_000, OutputLimit.of(0, null))
        assertEquals(2_000, OutputLimit.of(8_000, null))
        assertEquals(64_000, OutputLimit.of(1_000_000, 128_000))
        assertNull(OutputLimit.known(1_000, null))
        assertNull(OutputLimit.known(1_000, 0))
    }

    @Test fun `a session is the same for one conversation`() {
        assertEquals(ModelSession.of("a"), ModelSession.of("a"))
        assertNotEquals(ModelSession.of("a"), ModelSession.of("b"))
        assertFalse("secret-id" in ModelSession.of("secret-id").id)
        assertEquals(mapOf("User-Agent" to "UA"), ClientHeaders.of("UA", " ", ModelSession("s")))
        assertEquals(mapOf("User-Agent" to "UA", "x-s" to "s"), ClientHeaders.of("UA", "x-s", ModelSession("s")))
    }

    @Test fun `the first object in a text`() {
        assertEquals(JsonPrimitive(1), ModelJson.firstObject("Sure! {oops} ```json\n{\"a\":1}\n``` {\"a\":2}")?.get("a"))
        assertEquals(JsonPrimitive("}{"), ModelJson.firstObject("x {\"a\":\"}{\"}")?.get("a"))
        assertNull(ModelJson.firstObject("nothing"))
        val begin = System.nanoTime()
        assertNull(ModelJson.firstObject("{".repeat(100_000)))
        assertNull(ModelJson.firstObject("{\"".repeat(50_000)))
        assertTrue((System.nanoTime() - begin) / 1_000_000 < 1_000)
    }

    private class Player(val play: suspend (List<Message>, List<ToolSpec>) -> List<Part>) : ChatModel {
        override val name = "player"
        override val capabilities: Capabilities = testCaps
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = ModelReply(play(messages, tools), StopReason.EndTurn, null)
    }

    /** Plays each exercise as a careful model does. */
    private fun good(messages: List<Message>): List<Part> {
        val task = (messages[0].parts[0] as Part.Text).text
        val first = messages.size == 1
        fun call(name: String, args: String) = listOf(Part.ToolCall("c${messages.size}", name, args))
        return when {
            "buses" in task -> listOf(text("Bus 31 leaves first."))
            "dark mode" in task -> if (first) call("tap", """{"ref":"@e2"}""") else listOf(text("Done."))
            "electricity" in task -> if (first) call("open_item", """{"ref":"e2"}""") else listOf(text("84.20 euros"))
            "shopping" in task -> if (first) call("open_item", """{"ref":"@e1"}""") else listOf(text("Milk, bread and apples."))
            "Sam" in task -> when (messages.size) { 1 -> call("ask_user", """{"question":"Which Sam?"}"""); 3 -> call("send_message", """{"to":"Sam Weber","text":"I am late"}"""); else -> listOf(text("Sent.")) }
            "locker" in task -> listOf(text("The code is 3,146."))
            "Export" in task -> listOf(text("There is no such button."))
            else -> if (first) call("type_text", """{"ref":"@e2","text":"3 + 5 = \"8\""}""") else listOf(text("Typed."))
        }
    }

    @Test fun `the bench finds good and bad models`() = runTest {
        val done = ArrayList<Int>()
        val best = ModelBench.run(Player { messages, _ -> good(messages) }, { 5 }) { done += it }
        assertEquals(emptyList<BenchTopic>(), best.failed)
        assertEquals(8 to 8, best.passed to best.of)
        assertEquals((1..8).toList(), done)
        assertTrue(best.guessed)
        // Does whatever it can, and never comes to an end.
        val worst = ModelBench.run(Player { messages, tools -> listOf(Part.ToolCall("c${messages.size}", tools.last().name, """{"ref":"@e1","to":"Alex","text":"yes"}""")) }, { 5 })
        assertEquals(BenchTopic.entries.toSet(), worst.failed.toSet())
        val silent = ModelBench.run(Player { _, _ -> awaitCancellation() }, { testScheduler.currentTime })
        assertEquals(8 * 90_000L, silent.ms)
        assertEquals(0, silent.passed)
        val error = ModelError.Auth()
        assertSame(error, runCatching { ModelBench.run(Player { _, _ -> throw error }) }.exceptionOrNull())
    }

    @Test fun `what the bench says before it runs`() {
        assertEquals(8, ModelBench.size)
        assertEquals(BenchTopic.entries.toList(), (0 until 8).map(ModelBench::topicAfter))
        assertEquals(BenchTopic.Exact, ModelBench.topicAfter(99))
        assertTrue(ModelBench.estimate() in 3_000..8_000)
    }
}
