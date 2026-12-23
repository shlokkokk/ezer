package com.shlok.ezer.chat.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.chat.Exchange

class TurnGapTest {
    private fun desk(goal: String, reply: String) =
        Exchange(goal, emptyList(), ExchangeStatus.Done(reply, null), live = false, deskReply = reply)

    @Test
    fun anotherTurnWithoutUserWordsStandsApart() {
        val list = listOf(desk("ask", "first entry"), desk("", "report back"), desk("", "go on"), desk("then ask", "answer again"))
        assertEquals(0.dp, turnGapAbove(list, 0))
        assertEquals(TurnGap, ReplyGap + turnGapAbove(list, 1))
        assertEquals(TurnGap, ReplyGap + turnGapAbove(list, 2))
        assertEquals(0.dp, turnGapAbove(list, 3))
    }
}
