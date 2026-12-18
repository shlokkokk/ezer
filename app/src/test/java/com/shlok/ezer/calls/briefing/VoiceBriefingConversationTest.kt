package com.shlok.ezer.calls.briefing

import com.shlok.ezer.calls.CallTaskBrief
import com.shlok.ezer.calls.LiveVoiceEvent
import org.junit.Assert.*
import org.junit.Test

class VoiceBriefingConversationTest {
    private fun final(text: String) = LiveVoiceEvent.UserTranscript(text, true)

    @Test fun `only exact standalone owner finalized authorization is accepted`() {
        listOf("I'm done, make the call", "I am done, make the call.", " I'm done,make the call! ", "I’m done; make the call").forEach {
            assertTrue(it, VoiceBriefingAuthorization.matches(final(it)))
        }
        listOf("not that I'm done, make the call", "wait until I'm done, make the call", "I have not finished, make the call", "he said I'm done, make the call",
            "‘I'm done, make the call’", "“I'm done, make the call”", "I'm done, make the call?", "I am done, will you make the call",
            "I'm done, make the call, but do not call yet", "for example I'm done, make the call", "I'm done, make the call\nnot now", "go ahead and call",
        ).forEach { assertFalse(it, VoiceBriefingAuthorization.matches(final(it))) }
        assertFalse(VoiceBriefingAuthorization.matches(final("I'm done, make the call").copy(isFinal = false)))
        assertFalse(VoiceBriefingAuthorization.matches(final("I'm done, make the call").copy(isCompleteFinal = false)))
        assertFalse(VoiceBriefingAuthorization.matches(final("I'm done, make the call").copy(isCurrentTurn = false)))
    }

    @Test fun `complete owner instructions including corrections are preserved verbatim once`() {
        val conversation = VoiceBriefingConversation(null)
        assertNull(conversation.accept(final("ask what time it opens tomorrow, do not book")))
        assertNull(conversation.accept(final("change to the day after tomorrow, budget no more than two hundred")))
        val brief = conversation.accept(final("I'm done, make the call"))!!
        assertEquals("ask what time it opens tomorrow, do not book\nchange to the day after tomorrow, budget no more than two hundred", brief.context)
        assertEquals(brief, brief.validatedSnapshot())
        assertNull(conversation.accept(final("I'm done, make the call")))
    }

    @Test fun `late final fails rather than reordering an owner correction`() {
        val conversation = VoiceBriefingConversation(null)
        try {
            conversation.accept(final("I'm done, make the call").copy(isCurrentTurn = false))
            fail("must reject unknown turn ordering")
        } catch (_: VoiceBriefingFailure) { }
    }

    @Test fun `authorization cannot omit an unfinished earlier owner instruction`() {
        val conversation = VoiceBriefingConversation(CallTaskBrief("ask about price"))
        // Ordinary completed content is retained while a different item is unfinished.
        assertNull(conversation.accept(final("also ask whether tax is included").copy(hasUnresolvedPriorTurn = true)))
        assertEquals("also ask whether tax is included", conversation.ownerTranscript)
        try {
            conversation.accept(final("I'm done, make the call").copy(hasUnresolvedPriorTurn = true))
            fail("must not authorize with an unresolved earlier restriction")
        } catch (failure: VoiceBriefingFailure) {
            assertEquals("The earlier brief wasn't fully recognized; not dialed. Give the full brief again", failure.safeMessage.model)
        }
    }

    @Test fun `duplicate consecutive instruction finals do not duplicate immutable task`() {
        val conversation = VoiceBriefingConversation(null)
        conversation.accept(final("ask the opening hours"))
        conversation.accept(final("ask the opening hours"))
        assertEquals("ask the opening hours", conversation.accept(final("I'm done, make the call"))!!.context)
    }

    @Test fun `canceled conversation never returns snapshot`() {
        val conversation = VoiceBriefingConversation(CallTaskBrief("ask the opening hours"))
        conversation.cancel()
        assertNull(conversation.accept(final("I'm done, make the call")))
    }

    @Test fun `initial brief and spoken constraints all survive handoff`() {
        val conversation = VoiceBriefingConversation(CallTaskBrief("ask about price", listOf("tax included"), "two people", "no deposit paid"))
        conversation.accept(final("also ask whether they can issue an invoice"))
        val context = conversation.accept(final("I'm done, make the call"))!!.context
        listOf("ask about price", "tax included", "two people", "no deposit paid", "also ask whether they can issue an invoice").forEach { assertTrue(context.contains(it)) }
    }

    @Test fun `long instructions fail rather than silently truncate`() {
        val conversation = VoiceBriefingConversation(null)
        try {
            conversation.accept(final("z".repeat(CallTaskBrief.MAX_CONTEXT_CHARS + 1)))
            fail("must reject overflow")
        } catch (_: VoiceBriefingFailure) { }
    }

    @Test fun `incomplete final fails closed even if it is not the authorization phrase`() {
        try {
            VoiceBriefingConversation(null).accept(final("ask the price").copy(isCompleteFinal = false))
            fail("must not save partial instructions as a complete task")
        } catch (_: VoiceBriefingFailure) { }
    }

    @Test fun `authorizes on English completion phrase and provides English briefing prompt`() {
        listOf("I'm done, make the call", "i am done, make the call.", "Done, make the call!", "I'm done. Make the call.").forEach {
            assertTrue(it, VoiceBriefingAuthorization.matches(final(it)))
        }
        assertFalse(VoiceBriefingAuthorization.matches(final("I'm done, make the call").copy(isFinal = false)))
        assertTrue(VoiceBriefingConversation.promptFor("en").contains("Speak concisely in English"))
        assertTrue(VoiceBriefingConversation.promptFor("es").contains("Speak concisely in Spanish"))
        assertTrue(VoiceBriefingConversation.promptFor("en", "How can I help?").endsWith("Start by saying: How can I help?"))
        assertFalse(VoiceBriefingAuthorization.matches(final("I'm not done. Make the call.")))
        val brief = CallTaskBrief(goal = "Book a table", questions = listOf("Any window seat?"))
        assertTrue(VoiceBriefingConversation.briefContext(brief, "en").startsWith("\nThe owner has already filled in"))
        assertTrue(VoiceBriefingConversation.briefContext(brief, "en").contains("Must ask: Any window seat?"))
        assertTrue(VoiceBriefingConversation.promptFor(null).contains("Speak concisely in English"))
    }
}
