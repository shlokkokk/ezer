package com.shlok.ezer.chat.ui

import com.shlok.ezer.chat.ConversationSummary
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaitingAndRetryTest {
    private fun failed(reply: String = "", tasks: List<String> = emptyList()) =
        Exchange("hello", emptyList(), ExchangeStatus.Failed("no network"), live = false, deskReply = reply, deskTasks = tasks)

    @Test
    fun onlyAnEmptyLastFailureIsSentAgainWithoutAsking() {
        assertTrue(leavesNothing(listOf(failed()), 0))
        assertFalse("half an answer would be lost", leavesNothing(listOf(failed("Half an answer")), 0))
        assertFalse("a started task would be lost from the chat", leavesNothing(listOf(failed(tasks = listOf("t"))), 0))
        assertFalse("what came after would be lost", leavesNothing(listOf(failed(), failed()), 0))
        assertFalse(leavesNothing(listOf(failed().copy(status = ExchangeStatus.Cancelled(null))), 0))
        assertFalse(leavesNothing(emptyList(), 0))
    }

    @Test
    fun aChatWhoseTaskWaitsSaysSoInTheSideBar() {
        val all = listOf(ConversationSummary("a", "Table", 5L), ConversationSummary("b", "Trip", 4L), ConversationSummary("c", "Old", 3L))
        val rows = drawerSections(
            all, CurrentConversation("a", true, "Table", "Opening the app"), listOf("b"), { null }, now = 10L,
            otherSubtitle = { "Looking for trains" }, waiting = setOf("b", "c"),
        )
        assertEquals(listOf("Opening the app" to false, S.chat.deskPhaseNeedsYou to true), rows.running.map { it.subtitle to it.waiting })
        assertTrue("a chat with nothing running is never marked", rows.recent.none { it.waiting })
    }
}
