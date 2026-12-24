package com.shlok.ezer.core.translate

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslatorTest {
    private class Fake(private val answers: MutableList<() -> String>) : ChatModel {
        override val capabilities = Capabilities(contextTokens = 100_000, vision = false, toolCalls = false, reasoning = false)
        val asked = mutableListOf<String>()
        var system = ""

        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            this.system = system
            asked += (messages.single().parts.single() as Part.Text).text
            return ModelReply(listOf(Part.Text(answers.removeAt(0)())), StopReason.EndTurn, null)
        }
    }

    private val send = EnglishLine("chat.send", "Send", note = "Button")
    private val open = EnglishLine("chat.open", "Open {app}", mapOf("app" to "text"))

    @Test fun aWrongLineGetsOneMoreTryWithTheReason() = runBlocking {
        val model = Fake(mutableListOf(
            { "Here you are:\n```json\n{\"id\": \"chat.send\", \"text\": \"भेजें\"},\n{\"id\": \"chat.open\", \"text\": \"खोलें\"}\n{\"id\": \"x.y\", \"text\": \"z\"}\n```" },
            { "{\"id\": \"chat.open\", \"text\": \"{app} खोलें\"}" },
        ))
        val result = Translator(model, "hi").translate(listOf(send, open))
        assertEquals(mapOf("chat.send" to PackLine(send.state, "भेजें"), "chat.open" to PackLine(open.state, "{app} खोलें")), result.lines)
        assertTrue(result.refused.isEmpty())
        assertTrue(model.asked[1], "{app} is missing" in model.asked[1] && "chat.send" !in model.asked[1])
        assertTrue("Hindi" in model.system && "one, other" in model.system)
    }

    @Test fun aLineThatStaysWrongIsNotKept() = runBlocking {
        val result = Translator(Fake(mutableListOf({ "{\"id\": \"chat.send\", \"text\": \"भेजें\"}\n{\"id\": \"chat.op" }, { "Sorry" })), "hi").translate(listOf(send, open))
        assertEquals(setOf("chat.send"), result.lines.keys)
        assertEquals(setOf("chat.open"), result.refused.keys)
    }

    @Test fun aFailingModelIsTheProblemOfTheCaller() {
        assertThrows(IOException::class.java) { runBlocking { Translator(Fake(mutableListOf({ throw IOException("offline") })), "hi").translate(listOf(send)) } }
    }

    @Test fun batchesHoldEveryLineOnceAndStaySmall() {
        val lines = (1..130).map { EnglishLine("a.b$it", "word ".repeat(if (it % 10 == 0) 200 else 2)) } + EnglishLine("a.long", "x".repeat(9_000))
        val batches = Translator.batches(lines)
        assertEquals(lines, batches.flatten())
        assertTrue(batches.all { it.size in 1..40 && (it.size == 1 || it.sumOf { l -> l.text.length } <= 4_000) })
        val estimate = Translator.estimate(lines, "hi")
        assertEquals(batches.size, estimate.requests)
        assertTrue(estimate.tokensOut > Translator.estimate(lines, "de").tokensOut)
        assertEquals(Translator.Estimate(0, 0, 0, 0), Translator.estimate(emptyList(), "hi"))
    }
}
