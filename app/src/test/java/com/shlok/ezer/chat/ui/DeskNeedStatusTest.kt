package com.shlok.ezer.chat.ui

import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.task.TaskGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ChatReduce

class DeskNeedStatusTest {
    @Test fun takeoverKeepsReasonMessageAndPaymentLines() {
        val status = ChatReduce.needStatus(TaskState.WaitingTakeover("payment", "confirm payment", "movie ticket", "¥45", "Wanda Cinema"), { it })
        assertEquals(ExchangeStatus.NeedsTakeover("payment", "confirm payment", "movie ticket", "¥45", "Wanda Cinema"), status)
    }

    @Test fun heldThatNeedsYouIsAPausedCard() {
        val status = ChatReduce.needStatus(TaskState.Held(GateReason("x", "turn on accessibility first", resumable = true, needsYou = true)), { it })
        assertEquals(ExchangeStatus.Paused("turn on accessibility first", true), status)
    }

    @Test fun queuedLockedAndRunningDrawNothing() {
        assertNull(ChatReduce.needStatus(TaskState.Held(GateReason(GateReason.QUEUED, "queued no. 2")), { it }))
        assertNull(ChatReduce.needStatus(TaskState.Held(TaskGate.LOCKED), { it }))
        assertNull(ChatReduce.needStatus(TaskState.Idle, { it }))
    }

    @Test fun seatWaitDrawsNoCardAndShowsAWorkingLine() {
        val held = TaskState.Held(GateReason.waitingSeat("etc“buy groceries”finish with the phone", "c2"))
        assertNull(ChatReduce.needStatus(held, { it }))
        val ex = ChatReduce.state(Exchange("book tickets", emptyList(), ExchangeStatus.Working, live = true), held, { it })
        assertEquals(ExchangeStatus.Working, ex.status)
        assertEquals("etc“buy groceries”finish with the phone", ex.line)
    }

    @Test fun seatWaitLineKnowsHolderUntilTheSeatIsGranted() {
        val held = TaskState.Held(GateReason.waitingSeat("etc“buy groceries”finish with the phone", "c2"))
        val waiting = ChatReduce.state(Exchange("book tickets", emptyList(), ExchangeStatus.Working, live = true), held, { it })
        assertEquals("c2", waiting.seatHolder)
        assertNull(ChatReduce.state(waiting, TaskState.Running(step = 1, note = ""), { it }).seatHolder)
    }
}
