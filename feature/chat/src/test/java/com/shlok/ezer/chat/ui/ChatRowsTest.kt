package com.shlok.ezer.chat.ui

import com.shlok.ezer.chat.ChatTarget

import com.shlok.ezer.cap.phone.setup.PhoneSetupPrompt
import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.contracts.SteerNote
import com.shlok.ezer.contracts.SteerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatRowsTest {
    private fun count(
        exchanges: List<Exchange>,
        phoneSetupRow: Int? = null,
        hasBlocked: Boolean = false,
    ) = chatItemCount(exchanges, kept = null, phoneSetupRow, hasBlocked)

    @Test
    fun emptyAndBlockedStatesHaveTheirActualRows() {
        assertEquals(1, count(emptyList()))
        assertEquals(1, count(emptyList(), hasBlocked = true))
        assertEquals(1, count(emptyList(), phoneSetupRow = -1, hasBlocked = true))
    }

    @Test
    fun appendedTurnAdvancesTheTailBeforeLazyListMeasuresIt() {
        val previous = List(30) { Exchange("question $it", emptyList(), ExchangeStatus.Done("answer $it", null), live = false) }
        val oldTail = count(previous) - 1
        val sent = previous + Exchange("the new turn just sent", emptyList(), ExchangeStatus.Working, live = true)
        assertEquals(oldTail + 3, count(sent) - 1)
    }

    @Test
    fun streamingAnswerAndOptionalRowsStayAlignedWithTheDsl() {
        val working = Exchange("ask", emptyList(), ExchangeStatus.Working, live = true, draft = "answering")
        assertEquals(4, count(listOf(working)))
        val done = working.copy(status = ExchangeStatus.Done("answer", null), draft = null, runId = "run")
        assertEquals(3, count(listOf(done)))
        assertEquals(4, count(listOf(done), phoneSetupRow = -1))
        assertEquals(5, count(listOf(done), phoneSetupRow = -1, hasBlocked = true))
    }

    @Test
    fun setupLineFollowsTheTurnThatNeededThePhone() {
        val first = Exchange("open an app", emptyList(), ExchangeStatus.Failed("phone control is not ready"), live = false, runId = "run-1")
        val second = Exchange("chat a little", emptyList(), ExchangeStatus.Done("OK", null), live = false, runId = "run-2")
        val both = listOf(first, second)
        assertEquals(
            listOf("u0", "s0", "r0", "ps0", "u1", "s1", "r1"),
            chatItemKeys(both, kept = null, phoneSetupRow = phoneSetupRow(PhoneSetupPrompt.Need("c", "run-1"), "c", both), hasBlocked = false),
        )
        assertEquals(
            listOf("u0", "s0", "r0", "u1", "s1", "r1", "phone-setup"),
            chatItemKeys(both, kept = null, phoneSetupRow = phoneSetupRow(PhoneSetupPrompt.Need("c", "run-9"), "c", both), hasBlocked = false),
        )
    }

    @Test
    fun setupLineStaysOutOfOtherConversationsAndEmptyLists() {
        val ex = Exchange("ask", emptyList(), ExchangeStatus.Done("ans", null), live = false, runId = "run-1")
        val list = listOf(ex)
        assertEquals(null, phoneSetupRow(PhoneSetupPrompt.Need("other", "run-1"), "c", list))
        assertEquals(0, phoneSetupRow(PhoneSetupPrompt.Need("c", "run-1"), "c", list))
        assertEquals(-1, phoneSetupRow(PhoneSetupPrompt.Need("c", "run-9"), "c", list))
        assertEquals(-1, phoneSetupRow(PhoneSetupPrompt.Need("c", null), "c", list))
        assertEquals(null, phoneSetupRow(null, "c", list))
        assertEquals(null, phoneSetupRow(PhoneSetupPrompt.Need("c", "run-1"), "c", emptyList()))
    }

    @Test
    fun keysListRowsInTheSameOrderTheDslEmitsThem() {
        val working = Exchange("ask", emptyList(), ExchangeStatus.Working, live = true, draft = "answering")
        assertEquals(listOf("u0", "s0", "d0", "r0"), chatItemKeys(listOf(working), kept = null, phoneSetupRow = null, hasBlocked = false))

        val steer = SteerNote("s1", "change to window", SteerState.Joined, interrupted = "interrupted midway", finished = "changing")
        val done = Exchange(
            "buy tickets", emptyList(), ExchangeStatus.Done("done", null), live = false, runId = "run",
            steers = listOf(steer),
            files = listOf(SharedFile("a.txt", 1L, "a.txt", "content://a")),
        )
        assertEquals(
            listOf("u0", "m0-s1", "s0", "r0", "f0"),
            chatItemKeys(listOf(done), kept = null, phoneSetupRow = null, hasBlocked = false),
        )
    }

    @Test
    fun targetKeysPointAtTheRenderedRow() {
        val steer = SteerNote("s1", "change to window", SteerState.Joined, interrupted = "interrupted midway", finished = "changing")
        val done = Exchange(
            "buy tickets", emptyList(), ExchangeStatus.Done("done", null), live = false, runId = "run",
            steers = listOf(steer),
            files = listOf(SharedFile("a.txt", 1L, "a.txt", "content://a")),
        )
        val list = listOf(done)
        assertEquals("u0", chatTargetKey(list, ChatTarget.Message(0, null)))
        assertEquals("m0-s1", chatTargetKey(list, ChatTarget.Message(0, 0)))
        assertEquals("u0", chatTargetKey(list, ChatTarget.Reply(0, 0, interrupted = false)))
        assertEquals("u0", chatTargetKey(list, ChatTarget.Reply(0, 0, interrupted = true)))
        assertEquals("f0", chatTargetKey(list, ChatTarget.Files(0)))
        assertEquals("r0", chatTargetKey(list, ChatTarget.Status(0)))
        assertNull(chatTargetKey(list, ChatTarget.Message(1, null)))
    }

    @Test
    fun withdrawnSteerFallsBackToTheTurnStart() {
        val withdrawn = SteerNote("s1", "taken back words", SteerState.Withdrawn)
        val done = Exchange("ask", emptyList(), ExchangeStatus.Done("ans", null), live = false, steers = listOf(withdrawn))
        assertEquals("u0", chatTargetKey(listOf(done), ChatTarget.Message(0, 0)))
    }
}
