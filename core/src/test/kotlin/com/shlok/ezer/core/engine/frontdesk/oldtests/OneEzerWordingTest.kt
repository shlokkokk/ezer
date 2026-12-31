package com.shlok.ezer.core.engine.frontdesk.oldtests

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.context.Conversation
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.engine.frontdesk.*
import com.shlok.ezer.core.model.Part
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OneEzerWordingTest {
    private val inside = listOf("front desk", "frontdesk", "backend", "back end", "background task", "front desk", "back office")

    private fun assertNoInsideWords(where: String, text: String) {
        val lower = text.lowercase()
        for (word in inside) assertFalse("\"$word\" appears in $where", word in lower)
    }

    
    private fun withoutTheDontSayRule(prompt: String): String {
        val start = prompt.indexOf("- Never mention how it works inside")
        assertTrue("The prompt is missing the \"do not mention how it works inside\" rule", start >= 0)
        val end = prompt.indexOf("\n- ", start + 1).takeIf { it > 0 } ?: prompt.length
        return prompt.removeRange(start, end)
    }

    @Test fun replyPromptsSpeakAsOneEzer() {
        for (spoken in listOf(false, true)) {
            val prompt = DeskPrompt.user(spoken)
            assertTrue(prompt.startsWith(if (spoken) LlmBrain.SPOKEN_STYLE else "You are Ezer"))
            assertNoInsideWords("Reply prompt (spoken=$spoken)", withoutTheDontSayRule(prompt))
        }
    }

    @Test fun phonePromptSpeaksAsEzer() {
        assertNoInsideWords("Phone prompt", DeskPrompt.phone("goal: x", "policy"))
    }

    @Test fun markersAndToolDescriptionsCarryNoInsideWords() {
        assertNoInsideWords("Background marker", LlmBrain.BACKGROUND_PREFIX)
        for (set in DeskToolSet.entries) assertNoInsideWords("Tool notes $set", DeskTools.specs(set).joinToString("\n"))
    }

    @Test fun earlierTurnsShowOnlyEzer() {
        val turns = listOf(
            Turn("Book Japanese food for tomorrow", "OK, I will book it.", DeskTurn.STATUS, deskTasks = listOf("c1")),
            Turn("Also check the exchange rate", "", DeskTurn.STATUS, deskTasks = listOf("c2")),
            Turn("", "Japanese food is booked", DeskTurn.REPORT_STATUS, deskTasks = listOf("c1")),
        )
        val text = (Conversation.context(turns)!!.parts.single() as Part.Text).text
        assertNoInsideWords("Earlier rounds", text)
    }

    
    @Test fun foldedEarlierTurnsShowOnlyEzer() {
        assertNoInsideWords("Rounds cut from the start of history", LlmBrain.FOLDED_HEADER)
    }
}
