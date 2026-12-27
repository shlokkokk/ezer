package com.shlok.ezer.chat.ui

import com.shlok.ezer.core.engine.frontdesk.DeskTaskPhase
import com.shlok.ezer.core.engine.frontdesk.DeskTaskView
import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.chat.Exchange

class DeskCardsTest {
    private fun view(id: String, state: DeskTaskPhase = DeskTaskPhase.Running) = DeskTaskView(id, "task $id", state, null, null)
    private fun ask(goal: String, vararg tasks: String) = Exchange(goal, emptyList(), ExchangeStatus.Done("", null), live = false, deskReply = "OK", deskTasks = tasks.toList())

    @Test fun eachTaskCardSitsUnderTheTurnThatSentIt() {
        val turns = listOf(ask("order coffee", "a"), ask("check train tickets", "b", "c"))
        val desk = DeskCards.of(turns, listOf(view("a"), view("b"), view("c", DeskTaskPhase.NeedsYou)))
        assertEquals(
            listOf("u0", "r0", "dt-a", "u1", "r1", "dt-b", "dt-c"),
            chatItemKeys(turns, kept = null, phoneSetupRow = null, hasBlocked = false, desk = desk),
        )
        assertEquals(setOf("a", "b", "c"), desk.carded)
    }

    
    @Test fun reportsAndRepeatsDoNotDuplicateCards() {
        val report = Exchange("", emptyList(), ExchangeStatus.Done("", null), live = false, deskReply = "all set", deskTasks = listOf("a", "d"))
        val turns = listOf(ask("order coffee", "a"), report, ask("order another cup", "a", "gone"))
        val desk = DeskCards.of(turns, listOf(view("a", DeskTaskPhase.Done), view("d")))
        assertEquals(
            listOf("u0", "r0", "dt-a", "r1", "dt-d", "u2", "r2"),
            chatItemKeys(turns, kept = null, phoneSetupRow = null, hasBlocked = false, desk = desk),
        )
    }
}
