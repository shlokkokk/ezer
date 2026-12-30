package com.shlok.ezer.core.engine.frontdesk.oldtests

import com.shlok.ezer.core.engine.frontdesk.*

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeskEventTest {
    private fun running(narration: String?) = TaskState.Running(step = 1, note = "tap", narration = narration)

    private fun classify(previous: TaskState?, next: TaskState) = DeskEvents.classify("t1", previous, next)

    @Test
    fun idleToRunningIsStarted() {
        assertEquals(DeskEvent.Started("t1"), classify(TaskState.Idle, running("Open Settings")))
    }

    @Test
    fun firstSeenRunningIsStarted() {
        assertEquals(DeskEvent.Started("t1"), classify(null, running("Open Settings")))
    }

    @Test
    fun queuedToRunningIsStarted() {
        assertEquals(DeskEvent.Started("t1"), classify(TaskState.Held(GateReason.queued("1 ahead in line")), running(null)))
    }

    @Test
    fun seatWaitThenRunningIsNotStartedAgain() {
        val seat = TaskState.Held(GateReason.waitingSeat("Waiting for \"Groceries\" to finish with the phone", "c2"))
        assertNull(classify(running("Open Settings"), seat))
        assertNull(classify(seat, running("Open Settings")))
    }

    @Test
    fun seatWaitIsStillRunningPhase() {
        assertEquals(DeskTaskPhase.Running, deskPhaseOf(TaskState.Held(GateReason.waitingSeat("Waiting for another task to finish with the phone", null))))
    }

    @Test
    fun narrationChangeIsCleanedProgress() {
        val event = classify(running("Open Settings"), running("Tapped the \"Alex Chen's birthday party\" [120,340] row"))
        assertEquals(DeskEvent.Progress("t1", "Tapped the \"Alex Chen's birthday party\" row"), event)
    }

    @Test
    fun progressLineIsNotCut() {
        val event = classify(running("a"), running("w".repeat(500))) as DeskEvent.Progress
        assertEquals(500, event.line.length)
    }

    @Test
    fun narrationUnchangedAfterCleaningIsNull() {
        assertNull(classify(running("Tap [1,2]"), running("Tap [3,4]")))
    }

    @Test
    fun narrationBlankAfterCleaningIsNull() {
        assertNull(classify(running("Open Settings"), running("[120, 340]")))
        assertNull(classify(running("Open Settings"), running(null)))
    }

    @Test
    fun otherRunningFieldsChangingIsNull() {
        assertNull(classify(running("Open Settings"), TaskState.Running(step = 2, note = "swipe", narration = "Open Settings")))
    }

    @Test
    fun waitingInputIsNeedsAnswer() {
        assertEquals(
            DeskEvent.NeedsAnswer("t1", "Which one?", listOf("A", "B")),
            classify(running("Find a store"), TaskState.WaitingInput("Which one?", listOf("A", "B"))),
        )
    }

    @Test
    fun waitingConfirmationIsConfirmAction() {
        val next = TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.send, target = "Alex Chen", content = "Arrived", amount = null, app = "chat"))
        assertEquals(DeskEvent.NeedsAction("t1", ActionKind.Confirm), classify(running("Send a message"), next))
    }

    @Test
    fun waitingTakeoverIsTakeoverAction() {
        assertEquals(
            DeskEvent.NeedsAction("t1", ActionKind.Takeover),
            classify(running("Sign in"), TaskState.WaitingTakeover("login", "Please sign in")),
        )
    }

    @Test
    fun heldNeedingYouIsPrerequisiteAction() {
        val held = TaskState.Held(GateReason("unlock", needsYou = true))
        assertEquals(DeskEvent.NeedsAction("t1", ActionKind.Prerequisite), classify(running("Open"), held))
    }

    @Test
    fun heldNotNeedingYouIsNull() {
        assertNull(classify(running("Open"), TaskState.Held(GateReason("network"))))
    }

    @Test
    fun terminalStatesMapToTerminalEvents() {
        assertEquals(DeskEvent.Succeeded("t1", "Booked"), classify(running("order"), TaskState.Succeeded("Booked")))
        assertEquals(
            DeskEvent.Failed("t1", "Not found"),
            classify(running("Find"), TaskState.Failed("Not found", FailKind.GaveUp)),
        )
        assertEquals(DeskEvent.Cancelled("t1"), classify(running("Find"), TaskState.Cancelled))
    }

    @Test
    fun succeededAnswerKeepsTheWholeResult() {
        val event = classify(running("Read"), TaskState.Succeeded("x".repeat(20_000))) as DeskEvent.Succeeded
        assertEquals(20_000, event.answer.length)
    }

    @Test
    fun unchangedStateIsNull() {
        val waiting = TaskState.WaitingInput("Which one?", listOf("A", "B"))
        assertNull(classify(waiting, waiting))
        assertNull(classify(TaskState.Cancelled, TaskState.Cancelled))
        assertNull(classify(running("Open Settings"), running("Open Settings")))
    }

    @Test
    fun idleIsNull() {
        assertNull(classify(null, TaskState.Idle))
    }

    @Test
    fun stripDetailsRemovesCoordinatesOnly() {
        assertEquals("Tap \"Title\" \"x\" then tap", stripDetails("Tap [1, 2] (3, 4) \"Title\" \"x\" then tap"))
    }
}
