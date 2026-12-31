package com.shlok.ezer.voicecall

import com.shlok.ezer.chat.ConversationCall
import com.shlok.ezer.core.agent.Turn as ChatTurn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceCallTranscriptTest {

    private class Harness(conversationId: String? = "conv-9") {
        var now = 1_000L
        val appended = mutableListOf<Pair<String, ChatTurn>>()
        val recorded = mutableListOf<Pair<String, ConversationCall>>()
        val transcript = VoiceCallTranscript(
            conversationId = { conversationId },
            appendTurn = { id, turn -> appended += id to turn },
            nowMillis = { now },
            callId = "call-1",
            recordCall = { id, call -> recorded += id to call },
        )
    }

    @Test
    fun `combined question, ans, time`() {
        val h = Harness()
        h.transcript.onUser("what is the weather tomorrow")
        h.now = 2_000L
        h.transcript.onAssistant("sunny day tomorrow")
        h.transcript.onAssistant("highest 25 degrees")
        assertEquals(
            listOf(VoiceCallTranscript.Turn("what is the weather tomorrow", "sunny day tomorrow\nhighest 25 degrees", 1_000L)),
            h.transcript.turns(),
        )
    }

    @Test
    fun `a new user utterance closes the previous turn`() {
        val h = Harness()
        h.transcript.onUser("first sentence")
        h.transcript.onAssistant("reply one")
        h.now = 5_000L
        h.transcript.onUser("second sentence")
        h.transcript.onAssistant("reply two")
        assertEquals(
            listOf(
                VoiceCallTranscript.Turn("first sentence", "reply one", 1_000L),
                VoiceCallTranscript.Turn("second sentence", "reply two", 5_000L),
            ),
            h.transcript.turns(),
        )
    }

    @Test
    fun `what the assistant says before the user speaks forms an empty question turn`() {
        val h = Harness()
        h.transcript.onAssistant("hello, I am listening")
        assertEquals(listOf(VoiceCallTranscript.Turn("", "hello, I am listening", 1_000L)), h.transcript.turns())
    }

    @Test
    fun `blank text does not get in`() {
        val h = Harness()
        h.transcript.onUser("")
        h.transcript.onAssistant("   ")
        assertTrue(h.transcript.turns().isEmpty())
    }

    @Test
    fun `end is written back to the starting chat, same storage entry as chat`() = runTest {
        val h = Harness()
        h.transcript.onUser("take the cat for its vaccine")
        h.transcript.onAssistant("OK, written down")
        h.now = 3_000L
        h.transcript.onUser("also buy cat food")
        h.transcript.onAssistant("added to the list")
        h.transcript.close()
        assertEquals(2, h.appended.size)
        val (id1, t1) = h.appended[0]
        assertEquals("conv-9", id1)
        assertEquals("take the cat for its vaccine", t1.userText)
        assertEquals("OK, written down", t1.outcome)
        assertEquals(com.shlok.ezer.core.engine.agent.talk.DeskTurn.STATUS, t1.status)
        assertEquals(1_000L, t1.atMs)
        val (id2, t2) = h.appended[1]
        assertEquals("conv-9", id2)
        assertEquals("also buy cat food", t2.userText)
        assertEquals(3_000L, t2.atMs)
    }

    @Test
    fun `a last question with no answer is not written as empty outcome`() = runTest {
        val h = Harness()
        h.transcript.onUser("take the cat for its vaccine")
        h.transcript.onAssistant("OK, written down")
        h.now = 3_000L
        h.transcript.onUser("also buy cat food")
        h.transcript.close()
        assertEquals(1, h.appended.size)
        val (id, turn) = h.appended[0]
        assertEquals("conv-9", id)
        assertEquals("take the cat for its vaccine", turn.userText)
        assertEquals("OK, written down", turn.outcome)
    }

    @Test
    fun `questions with no answers the whole way write nothing at all`() = runTest {
        val h = Harness()
        h.transcript.onUser("hello hello, can you hear")
        h.transcript.close()
        assertTrue(h.appended.isEmpty())
    }

    @Test
    fun `empty question turns are not written back`() = runTest {
        val h = Harness()
        h.transcript.onAssistant("hello, I am listening")
        h.transcript.close()
        assertTrue(h.appended.isEmpty())
    }

    @Test
    fun `a repeated end is not written twice`() = runTest {
        val h = Harness()
        h.transcript.onUser("first sentence")
        h.transcript.onAssistant("ans")
        h.transcript.close()
        h.transcript.close()
        assertEquals(1, h.appended.size)
    }

    @Test
    fun `nothing is written when no chat started it`() = runTest {
        val h = Harness(conversationId = null)
        h.transcript.onUser("first sentence")
        h.transcript.onAssistant("ans")
        h.transcript.close()
        assertTrue(h.appended.isEmpty())
    }

    @Test
    fun `the batch still finishes writing when the caller coroutine is cancelled`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val appended = mutableListOf<String>()
        val transcript = VoiceCallTranscript(
            conversationId = { "conv-9" },
            appendTurn = { _, turn ->
                appended += turn.userText
                if (appended.size == 1) scope.cancel()
                delay(1)
            },
            nowMillis = { 7L },
        )
        transcript.onUser("first sentence")
        transcript.onAssistant("A")
        transcript.onUser("second sentence")
        transcript.onAssistant("B")
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { transcript.close() }
        advanceUntilIdle()
        job.join()
        assertEquals(listOf("first sentence", "second sentence"), appended)
    }

    @Test
    fun `turns that dispatched a task are written back with the task id,written even without an answer`() = runTest {
        val h = Harness()
        h.transcript.onTask("t0")
        h.transcript.onUser("book Japanese food for tomorrow night")
        h.transcript.onTask("t1")
        h.transcript.onTask("t1")
        h.transcript.onUser("check the weather again")
        h.transcript.onTask("t2")
        h.transcript.close()
        assertEquals(listOf(listOf("t1"), listOf("t2")), h.appended.map { it.second.deskTasks })
        assertEquals(listOf("book Japanese food for tomorrow night", "check the weather again"), h.appended.map { it.second.userText })
    }

    @Test
    fun `written after every turn,without waiting for hang-up,hang-up only backfills the last turn`() = runTest {
        val appended = mutableListOf<String>()
        val transcript = VoiceCallTranscript(
            conversationId = { "conv-9" },
            appendTurn = { _, turn -> appended += turn.userText + "=" + turn.outcome },
            nowMillis = { 7L },
            writeScope = this,
        )
        transcript.onUser("first sentence")
        transcript.onAssistant("A")
        advanceUntilIdle()
        assertTrue("the turn still being answered is not written yet", appended.isEmpty())
        transcript.onUser("second sentence")
        advanceUntilIdle()
        assertEquals(listOf("first sentence=A"), appended)
        transcript.onUser("third sentence")
        transcript.onAssistant("C")
        advanceUntilIdle()
        assertEquals(listOf("first sentence=A"), appended)
        transcript.close()
        assertEquals("hang-up backfills the last turn,already written is not rewritten", listOf("first sentence=A", "third sentence=C"), appended)
        transcript.close()
        assertEquals(2, appended.size)
    }

    @Test
    fun `every turn written to the conversation carries this call id`() = runTest {
        val h = Harness()
        h.transcript.onUser("what is the time")
        h.transcript.onAssistant("nine o'clock")
        h.transcript.close()
        assertEquals(listOf("call-1"), h.appended.map { it.second.callId })
    }

    @Test
    fun `connecting records an unfinished call,hang-up backfills the end, the reason and whether anything was said`() = runTest {
        val recorded = mutableListOf<ConversationCall>()
        var now = 5_000L
        val transcript = VoiceCallTranscript(
            conversationId = { "conv-9" },
            appendTurn = { _, _ -> },
            nowMillis = { now },
            writeScope = this,
            callId = "call-1",
            recordCall = { _, call -> recorded += call },
        )
        transcript.onConnected(4_000L)
        transcript.onConnected(4_500L)
        advanceUntilIdle()
        assertEquals(listOf(ConversationCall("call-1", 4_000L)), recorded)
        transcript.onUser("weather tomorrow")
        transcript.onAssistant("sunny")
        now = 9_000L
        transcript.close(ConversationCall.END_IDLE)
        assertEquals(ConversationCall("call-1", 4_000L, 9_000L, ConversationCall.END_IDLE, spoke = true), recorded.last())
        assertEquals(2, recorded.size)
    }

    @Test
    fun `calls with nothing said are also recorded,marked as silent`() = runTest {
        val h = Harness()
        h.transcript.onConnected(500L)
        h.transcript.onUser("hey")
        h.transcript.close()
        val call = h.recorded.single().second
        assertFalse(call.spoke)
        assertEquals(500L, call.startMs)
        assertEquals(ConversationCall.END_HANGUP, call.endReason)
        assertTrue(h.appended.isEmpty())
    }

    @Test
    fun `unanswered calls are not recorded`() = runTest {
        val h = Harness()
        h.transcript.close()
        assertTrue(h.recorded.isEmpty())
    }
}
