package com.shlok.ezer.chat

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConversationTitlerTest {
    @get:Rule val tmp = TemporaryFolder()

    
    private class Titler(private val reply: String = "", private val fail: Boolean = false, private val hang: Boolean = false) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8_000, reasoning = false)
        val requests = mutableListOf<List<Message>>()
        var system: String? = null
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            this.system = system
            requests += messages
            if (fail) error("offline")
            if (hang) delay(60_000)
            return ModelReply(listOf(Part.Text(reply)), StopReason.EndTurn, null)
        }
    }

    private fun store() = ConversationStore(tmp.newFolder("c"))
    private fun text(m: Titler) = m.requests.single().flatMap { it.parts }.filterIsInstance<Part.Text>().joinToString("") { it.text }

    @Test fun titlesTheFirstMessageOnce() = runBlocking {
        val s = store()
        val id = s.newConversation()
        val m = Titler("Nearby Sichuan food")
        ConversationTitler.ensure(s, id, "find the best rated Sichuan food nearby", models = { listOf(m) })
        assertEquals("Nearby Sichuan food", s.title(id))
        val again = Titler("Another name")
        ConversationTitler.ensure(s, id, "a second message", models = { listOf(again) })
        assertEquals("Nearby Sichuan food", s.title(id))
        assertTrue(again.requests.isEmpty())
    }

    @Test fun promptCarriesOnlyTheFirstMessage() = runBlocking {
        val m = Titler("Book train tickets")
        ConversationTitler.generate(listOf(m), "book train tickets for tomorrow")
        assertEquals("<message>\nbook train tickets for tomorrow\n</message>", text(m))
    }

    
    @Test fun pageContextIsNotPartOfTheTitleInput() = runBlocking {
        val m = Titler("Pick headphones")
        val first = com.shlok.ezer.core.engine.agent.talk.AttachedPage.compose(
            com.shlok.ezer.core.engine.agent.talk.AttachedPage.Page("https://shop.example.com/s", "Search results"), "pick the best reviewed one")
        assertEquals("Pick headphones", ConversationTitler.generate(listOf(m), first))
        assertTrue(text(m).contains("pick the best reviewed one"))
        assertFalse(text(m).contains("shop.example.com"))
    }

    @Test fun notRegeneratedOnceTheConversationHasTurns() = runBlocking {
        val s = store()
        val id = s.newConversation()
        s.append(id, Turn("check the weather", "sunny", "succeeded"))
        val m = Titler("Weather")
        ConversationTitler.ensure(s, id, "check the weather", models = { listOf(m) })
        assertNull(s.title(id))
        assertTrue(m.requests.isEmpty())
        assertEquals("check the weather", s.list().single().title)
    }

    @Test fun failureLeavesNoTitle() = runBlocking {
        val s = store()
        val id = s.newConversation()
        ConversationTitler.ensure(s, id, "check the weather", models = { listOf(Titler(fail = true)) })
        assertNull(s.title(id))
        s.append(id, Turn("check the weather", "sunny", "succeeded"))
        assertEquals("check the weather", s.list().single().title)
    }

    @Test fun fallsBackToTheNextModelAndTimesOut() = runBlocking {
        assertEquals("Weather", ConversationTitler.generate(listOf(Titler(fail = true), Titler("Weather")), "check the weather"))
        assertNull(ConversationTitler.generate(listOf(Titler(hang = true)), "check the weather", timeoutMs = 50))
        assertNull(ConversationTitler.generate(emptyList(), "check the weather"))
    }

    @Test fun screenOnlyMessageIsNotTitled() = runBlocking {
        val m = Titler("Screen")
        val line = com.shlok.ezer.core.engine.screen.user.UserScreenMessage.line("abc")
        assertNull(ConversationTitler.generate(listOf(m), line))
        assertTrue(m.requests.isEmpty())
        ConversationTitler.generate(listOf(m), line + "\nwhat is this")
        assertEquals("<message>\nwhat is this\n</message>", text(m))
    }

    @Test fun cleansTheReply() {
        assertEquals("Nearby Sichuan food", ConversationTitler.clean("\u201cNearby Sichuan food\u201d"))
        assertEquals("Nearby Sichuan food", ConversationTitler.clean("Title: Nearby Sichuan food."))
        assertEquals("Book train", ConversationTitler.clean("\"Book train\"\nan extra explanation"))
        assertNull(ConversationTitler.clean("\u4e00".repeat(40)))
        assertNull(ConversationTitler.clean("Sorry, I can't open the settings on your device, but I can tell you how"))
        assertEquals("\u4e00".repeat(16), ConversationTitler.clean("\u4e00".repeat(16)))
        assertNull(ConversationTitler.clean("  \n "))
        assertNull(ConversationTitler.clean("\u201c\u201d"))
    }

    @Test fun titleCarriesLanguageDirective() = runBlocking {
        val s = store()
        val id = s.newConversation()
        val m = Titler("Open WhatsApp")
        ConversationTitler.ensure(s, id, "open whatsapp say hello to Leo", models = { listOf(m) }, language = "en")
        val capturedSystemPrompt = m.system!!
        assertTrue(capturedSystemPrompt.contains("Communication & Reasoning Language"))
        assertTrue(capturedSystemPrompt.contains("final replies in English"))
        assertEquals("Open WhatsApp", s.title(id))
    }

    @Test fun nullAndSystemMirrorUserPromptWithoutFabricatedTag() = runBlocking {
        for (language in listOf(null, "", "system")) {
            val m = Titler("Open WhatsApp")
            ConversationTitler.generate(listOf(m), "open whatsapp say hello to Leo", language = language)
            val capturedSystemPrompt = m.system!!
            assertTrue(capturedSystemPrompt.contains("Always mirror the language of the user's prompt"))
            assertFalse(capturedSystemPrompt.contains("final replies in English."))
        }
    }

    @Test fun cjkAndAlphabeticTitlesUseDifferentLimits() = runBlocking {
        assertEquals("\u754c".repeat(16), ConversationTitler.generate(listOf(Titler("\u754c".repeat(16))), "name this", language = "en"))
        assertNull(ConversationTitler.generate(listOf(Titler("\u754c".repeat(17))), "name this", language = "en"))
        assertEquals("a".repeat(40), ConversationTitler.generate(listOf(Titler("a".repeat(40))), "name this", language = "en"))
        assertNull(ConversationTitler.generate(listOf(Titler("a".repeat(41))), "name this", language = "en"))
    }

    @Test fun mixedScriptTitleUsesDeterministicLimit() = runBlocking {
        for (cjk in listOf("\u754c", "\u8c48", "\uD840\uDC00")) {
            assertNull(cjk, ConversationTitler.generate(listOf(Titler("a".repeat(20) + cjk)), "name this", language = "en"))
            assertEquals(cjk, "a".repeat(10) + cjk, ConversationTitler.generate(listOf(Titler("a".repeat(10) + cjk)), "name this", language = "en"))
        }
    }

    
    @Test fun aReplyInsteadOfATitleFallsToTheNextModel() = runBlocking {
        val answering = Titler("Sorry, I can't open the settings on your device, but you can check the battery there")
        assertEquals("Check battery status", ConversationTitler.generate(listOf(answering, Titler("Check battery status")), "open settings and check the battery"))
        assertNull(ConversationTitler.generate(listOf(answering), "open settings and check the battery"))
    }

    
    @Test fun legacyAndRenamedTitlesAtTheLimitSurviveReopening() {
        val dir = tmp.newFolder("titles")
        val s = ConversationStore(dir)
        val legacy = s.newConversation()
        val renamed = s.newConversation()
        java.io.File(dir, "$legacy.title").writeText("\u9879\u76ee".repeat(8))
        assertTrue(s.setTitle(renamed, "Model title"))
        assertTrue(s.titleByModel(renamed))
        assertTrue(s.rename(renamed, "a".repeat(40)))

        val reopened = ConversationStore(dir)
        assertEquals("\u9879\u76ee".repeat(8), reopened.title(legacy))
        assertEquals("a".repeat(40), reopened.title(renamed))
        assertFalse(reopened.titleByModel(renamed))
        assertFalse(reopened.setTitle(legacy, "New title"))
    }

    @Test fun titleRoundTripsAndShowsInTheList() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        assertFalse(a.setTitle(id, "  "))
        assertTrue(a.setTitle(id, "Nearby Sichuan food"))
        assertFalse(a.setTitle(id, "Changed"))
        a.append(id, Turn("find the best rated Sichuan food nearby", "ok", "succeeded"))
        val b = ConversationStore(dir)
        assertEquals("Nearby Sichuan food", b.title(id))
        assertEquals("Nearby Sichuan food", b.list().single().title)
        assertEquals(listOf("find the best rated Sichuan food nearby"), b.turns(id).map { it.userText })
        assertNull(b.title("missing"))
    }
}
