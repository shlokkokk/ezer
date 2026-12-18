package com.shlok.ezer.calls

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.frontdesk.DeskNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnerQuestionsTest {
    private val written = mutableListOf<Pair<String, Turn>>()
    private val questions = OwnerQuestions(
        write = { id, turn -> written += id to turn },
        askedLine = { question, notified -> "ask: $question" + if (notified) "" else "(notifications off)" },
        answeredLine = { "passed on" },
        withdrawnLine = { "withdrawn" },
    )

    @Test fun theQuestionLandsInTheOwnersConversation() {
        questions.open("chat-1", "can it move to Sunday", notified = true) {}
        val (id, turn) = written.single()
        assertEquals("chat-1", id)
        assertEquals("", turn.userText)
        assertEquals("ask: can it move to Sunday", turn.outcome)
        assertEquals(DeskNotifier.STATUS, turn.status)
    }

    @Test fun theNextMessageInThatConversationAnswersAndTheNotificationReplyIsThenIgnored() {
        val answers = mutableListOf<String>()
        val handle = questions.open("chat-1", "when does it arrive", notified = true) { answers += it }
        assertFalse(questions.answerIn("chat-2", "seven o'clock"))
        assertTrue(questions.answerIn("chat-1", "seven o'clock"))
        assertEquals(listOf("seven o'clock"), answers)
        assertEquals("seven o'clock", written.last().second.userText)
        assertEquals("passed on", written.last().second.outcome)
        assertFalse(questions.answer(handle.token, "eight o'clock"))
        assertFalse(questions.answerIn("chat-1", "nine o'clock"))
        assertNull(questions.question(handle.token))
        assertEquals(listOf("seven o'clock"), answers)
    }

    @Test fun aNotificationReplyWinsAndIsRecordedInTheConversationToo() {
        val answers = mutableListOf<String>()
        val handle = questions.open("chat-1", "do you want a private room", notified = true) { answers += it }
        assertTrue(questions.answer(handle.token, "don't"))
        assertEquals(listOf("don't"), answers)
        assertEquals("don't", written.last().second.userText)
        assertFalse(questions.answerIn("chat-1", "want"))
    }

    @Test fun aCallWithoutAnOwnerConversationOnlyAnswersThroughTheNotification() {
        val answers = mutableListOf<String>()
        val handle = questions.open(null, "how many people", notified = true) { answers += it }
        assertTrue(written.isEmpty())
        assertEquals("how many people", questions.question(handle.token))
        assertTrue(questions.answer(handle.token, "four of them"))
        assertEquals(listOf("four of them"), answers)
        assertTrue(written.isEmpty())
    }

    @Test fun aQuietQuestionSaysSoInTheConversation() {
        questions.open("chat-1", "when does it arrive", notified = false) {}
        assertEquals("ask: when does it arrive(notifications off)", written.single().second.outcome)
    }

    @Test fun cancelledQuestionsTakeNoAnswer() {
        val handle = questions.open("chat-1", "when does it arrive", notified = true) { error("no answer after cancel") }
        questions.cancel(handle.token)
        assertFalse(questions.answerIn("chat-1", "seven o'clock"))
        assertFalse(questions.answer(handle.token, "seven o'clock"))
        assertEquals(1, written.size)
    }

    @Test fun blankAnswersDoNotCount() {
        val handle = questions.open("chat-1", "when does it arrive", notified = true) { error("blank is not an answer") }
        assertFalse(questions.answerIn("chat-1", "  "))
        assertFalse(questions.answer(handle.token, ""))
        assertEquals("when does it arrive", questions.question(handle.token))
    }

    @Test fun aQuestionLeftOpenAtHangupIsWithdrawnInTheConversation() {
        val handle = questions.open("chat-1", "do you want it spicy", notified = true) { error("no answer after hangup") }
        questions.withdraw(handle.token)
        assertEquals(listOf("ask: do you want it spicy", "withdrawn"), written.map { it.second.outcome })
        assertEquals("", written.last().second.userText)
        assertEquals(DeskNotifier.STATUS, written.last().second.status)
        assertFalse(questions.answerIn("chat-1", "add"))
        questions.withdraw(handle.token)
        val answered = questions.open("chat-1", "when does it arrive", notified = true) {}
        assertTrue(questions.answerIn("chat-1", "seven o'clock"))
        questions.withdraw(answered.token)
        assertEquals(4, written.size)
        questions.withdraw(questions.open(null, "how many people", notified = true) {}.token)
        assertEquals(4, written.size)
    }
}
