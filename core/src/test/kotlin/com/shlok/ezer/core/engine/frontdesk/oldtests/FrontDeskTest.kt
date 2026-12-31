package com.shlok.ezer.core.engine.frontdesk.oldtests

import com.shlok.ezer.core.engine.frontdesk.*

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FrontDeskTest {
    
    private class FakePort : DeskTaskPort {
        val states = HashMap<String, MutableStateFlow<TaskState>>()
        val positions = HashMap<String, Int>()

        fun add(taskId: String, state: TaskState = TaskState.Idle) = MutableStateFlow(state).also { states[taskId] = it }

        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome = error("unused")
        override fun state(taskId: String): StateFlow<TaskState>? = states[taskId]
        override fun queuePosition(taskId: String): Int? = positions[taskId]
        override fun steer(taskId: String, words: String) = false
        override fun answer(taskId: String, words: String) = false
        override fun cancel(taskId: String) = false

        
        val notes = HashMap<String, String>()
        override suspend fun closingNote(taskId: String, end: TaskState.Terminal): String? = notes[taskId]
    }

    
    private class FakeSurface(var online: Boolean = true) : DeskSurface {
        val delivered = mutableListOf<DeskReport>()
        val gates = ArrayDeque<CompletableDeferred<Unit>>()
        var hold = false

        override suspend fun deliver(report: DeskReport): Boolean {
            if (hold) CompletableDeferred<Unit>().also { gates.addLast(it) }.await()
            if (online) delivered += report
            return online
        }
    }

    private class FakeSink : DeskSink {
        val recorded = mutableListOf<Pair<String, DeskReport>>()
        override suspend fun record(conversationId: String, report: DeskReport) {
            recorded += conversationId to report
        }
    }

    private val port = FakePort()
    private val ledger = DeskLedger()
    private val sink = FakeSink()
    private var now = 0L

    private fun TestScope.desk() = FrontDesk("c1", backgroundScope, port, ledger, ReportPolicy(clock = { now }), sink, clock = { now })

    private fun running(narration: String? = null) = TaskState.Running(step = 1, note = "", narration = narration)

    @Test
    fun closingNotesComeBackToTheChat() = runTest {
        val stopped = port.add("t1", running())
        val failed = port.add("t2", running())
        val bare = port.add("t3", running())
        port.notes["t1"] = "Found 3 places, prices not compared yet"
        port.notes["t2"] = "Already signed in"
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "Compare prices")
        desk.track("t2", "Book tickets")
        desk.track("t3", "Check the weather")
        runCurrent()
        stopped.value = TaskState.Cancelled
        failed.value = TaskState.Failed("No network", FailKind.Environment)
        bare.value = TaskState.Cancelled
        runCurrent()
        assertEquals(
            setOf(DeskEvent.Cancelled("t1", "Found 3 places, prices not compared yet"), DeskEvent.Failed("t2", "No network", "Already signed in")),
            surface.delivered.map { it.event }.toSet(),
        )
    }

    @Test
    fun trackSubscribesAndEmitsReportsToSurface() = runTest {
        val state = port.add("t1")
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "Book a meeting room")
        runCurrent()

        state.value = TaskState.WaitingInput("What time should I book?", listOf("Ten", "Eleven"))
        runCurrent()

        assertEquals(listOf(DeskReport(DeskEvent.NeedsAnswer("t1", "What time should I book?", listOf("Ten", "Eleven")), "Book a meeting room")), surface.delivered)
        assertTrue(sink.recorded.isEmpty())
        assertEquals(DeskTaskPhase.NeedsYou, desk.active.value.single().state)
    }

    @Test
    fun reportsFallBackToSinkWhenNoSurface() = runTest {
        val state = port.add("t1")
        val desk = desk()
        desk.track("t1", "Book a meeting room")
        runCurrent()
        state.value = TaskState.WaitingInput("What time should I book?")
        runCurrent()

        val offline = FakeSurface(online = false)
        desk.attach(offline)
        state.value = TaskState.Failed("All meeting rooms are full", FailKind.GaveUp)
        runCurrent()

        assertEquals(
            listOf(
                "c1" to DeskReport(DeskEvent.NeedsAnswer("t1", "What time should I book?", null), "Book a meeting room"),
                "c1" to DeskReport(DeskEvent.Failed("t1", "All meeting rooms are full"), "Book a meeting room"),
            ),
            sink.recorded,
        )
        assertTrue(offline.delivered.isEmpty())
    }

    @Test
    fun reportWaitsForCurrentReplyAndIsDeliveredOnce() = runTest {
        val state = port.add("t1")
        port.positions["t1"] = 1
        val desk = desk()
        val first = FakeSurface().apply { hold = true }
        desk.attach(first)
        desk.track("t1", "Book a meeting room")
        runCurrent()

        port.positions.remove("t1")
        state.value = running()
        runCurrent()
        state.value = TaskState.WaitingInput("What time should I book?")
        runCurrent()
        state.value = TaskState.WaitingConfirmation(confirmation())
        runCurrent()
        assertEquals(1, first.gates.size)
        assertTrue(first.delivered.isEmpty())

        first.gates.removeFirst().complete(Unit)
        runCurrent()
        first.gates.removeFirst().complete(Unit)
        runCurrent()
        assertEquals(
            listOf(DeskEvent.Started("t1"), DeskEvent.NeedsAnswer("t1", "What time should I book?", null)),
            first.delivered.map { it.event },
        )

        val second = FakeSurface()
        desk.attach(second)
        first.gates.removeFirst().completeExceptionally(CancellationException("The user spoke"))
        runCurrent()
        assertEquals(listOf(DeskEvent.NeedsAction("t1", ActionKind.Confirm)), second.delivered.map { it.event })
        assertEquals(2, first.delivered.size)
        assertTrue(sink.recorded.isEmpty())

        second.hold = true
        state.value = TaskState.Succeeded("Booked the meeting room for ten")
        runCurrent()
        desk.attach(FakeSurface(online = false)).close()
        second.gates.removeFirst().completeExceptionally(CancellationException("The user spoke"))
        runCurrent()
        assertEquals(listOf(DeskEvent.Succeeded("t1", "Booked the meeting room for ten")), sink.recorded.map { it.second.event })
        assertEquals(1, second.delivered.size)
    }

    @Test
    fun attachedShowsWhoHoldsTheDesk() = runTest {
        val desk = desk()
        val first = FakeSurface()
        val second = FakeSurface()
        assertEquals(null, desk.attached.value)
        val a = desk.attach(first)
        assertTrue(desk.attached.value === first)
        val b = desk.attach(second)
        a.close()
        assertTrue(desk.attached.value === second)
        b.close()
        assertEquals(null, desk.attached.value)
    }

    @Test
    fun terminalStopsSubscriptionAndActiveDropsAfterDone() = runTest {
        val state = port.add("t1", running("Open Calendar"))
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "Book a meeting room")
        runCurrent()
        assertEquals(DeskTaskView("t1", "Book a meeting room", DeskTaskPhase.Running, "Open Calendar", null, startedAt = 0L, steps = listOf(DeskStep("Open Calendar", 0L))), desk.active.value.single())

        state.value = TaskState.Succeeded("Booked")
        runCurrent()
        state.value = TaskState.Failed("Should not see this again", FailKind.GaveUp)
        runCurrent()

        assertEquals(listOf(DeskEvent.Succeeded("t1", "Booked")), surface.delivered.map { it.event })
        assertEquals(DeskTaskPhase.Done, desk.active.value.single().state)
    }

    
    @Test
    fun taskStartedRightAwayIsNotReportedAsStarted() = runTest {
        val state = port.add("t1")
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "Book a meeting room")
        runCurrent()

        state.value = running("Open Calendar")
        runCurrent()
        now = 10_000
        state.value = running("Find the event")
        runCurrent()
        assertTrue(surface.delivered.isEmpty())

        now = 90_000
        state.value = running("Pick a time")
        runCurrent()
        assertEquals(listOf(DeskEvent.Progress("t1", "Pick a time")), surface.delivered.map { it.event })
    }

    @Test
    fun activeKeepsEveryVerbatimStepOnTheBoard() = runTest {
        val state = port.add("t1", running("Open \"Calendar\" [10,20]"))
        val desk = desk()
        desk.track("t1", "Book a meeting room")
        runCurrent()
        val narrations = (1..120).map { "Step $it: look up trains from \"Boston South\" to \"New York Penn\" leaving the morning of Dec 19" }
        for (narration in narrations) {
            state.value = running(narration)
            runCurrent()
        }
        val view = desk.active.value.single()
        assertEquals(listOf("Open \"Calendar\"") + narrations, view.steps.map { it.text })
        assertEquals(narrations.last(), view.line)
        val board = DeskBoard.render(desk.active.value)!!
        assertTrue(board, board.contains("Open \"Calendar\" → Step 1") && board.endsWith(narrations.last()))
    }

    @Test
    fun activeKeepsEveryStepWithItsTimeAndWhatItWaitsOn() = runTest {
        ledger.add(DeskTaskEntry("t1", "Book a meeting room", "Book a meeting room for ten tomorrow", 0L))
        now = 1_000L
        val state = port.add("t1", running("Open \"Calendar\" [10,20]"))
        val desk = desk()
        desk.track("t1", "Book a meeting room")
        runCurrent()
        for ((at, narration) in listOf(3_000L to "Open \"Schedule\" [1,2]", 5_000L to "Find the event", 9_000L to "Pick a time", 12_000L to "Find the event")) {
            now = at
            state.value = running(narration)
            runCurrent()
        }
        now = 15_000L
        state.value = TaskState.WaitingInput("Book the \"Third floor\" room or the \"Fifth floor\" one?", listOf("Third floor", "Fifth floor"))
        runCurrent()

        val view = desk.active.value.single()
        assertEquals("Book a meeting room for ten tomorrow", view.goal)
        assertEquals(1_000L, view.startedAt)
        assertEquals(
            listOf(DeskStep("Open \"Calendar\"", 1_000L), DeskStep("Open \"Schedule\"", 3_000L), DeskStep("Find the event", 5_000L), DeskStep("Pick a time", 9_000L),
                DeskStep("Find the event", 12_000L), DeskStep("Book the \"Third floor\" room or the \"Fifth floor\" one?", 15_000L)),
            view.steps,
        )
        assertEquals(DeskNeed("Book the \"Third floor\" room or the \"Fifth floor\" one?", listOf("Third floor", "Fifth floor")), view.need)
        assertEquals(15_000L, view.updatedAt)
        assertTrue(DeskBoard.render(desk.active.value)!!, "Book the \"Third floor\" room or the \"Fifth floor\" one? (options: Third floor | Fifth floor)" in DeskBoard.render(desk.active.value)!!)

        now = 20_000L
        state.value = TaskState.WaitingTakeover("pay", "Needs you to confirm the payment yourself")
        runCurrent()
        assertEquals(DeskNeed("Needs you to confirm the payment yourself", action = ActionKind.Takeover), desk.active.value.single().need)

        state.value = TaskState.Succeeded("x".repeat(20_000))
        runCurrent()
        val done = desk.active.value.single()
        assertEquals(null, done.need)
        assertEquals(7, done.steps.size)
    }

    @Test
    fun seatWaitLineKeepsHolderTitleAndJumpTarget() = runTest {
        port.add("t3", TaskState.Held(GateReason.waitingSeat("Waiting for \"Groceries\" to finish with the phone", "c2")))
        val desk = desk()
        desk.track("t3", "Book tickets")
        runCurrent()
        val view = desk.active.value.single()
        assertEquals("Waiting for \"Groceries\" to finish with the phone", view.line)
        assertEquals("c2", view.jumpTo)
    }

    @Test
    fun queuedTaskShowsPositionAndReportsStartWhenItsTurnComes() = runTest {
        val state = port.add("t2", TaskState.Held(GateReason.queued("1 ahead")))
        port.positions["t2"] = 1
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t2", "Track a parcel")
        runCurrent()
        assertEquals(DeskTaskView("t2", "Track a parcel", DeskTaskPhase.Queued, null, 1), desk.active.value.single().copy(line = null))

        port.positions.remove("t2")
        state.value = running()
        runCurrent()
        assertEquals(listOf(DeskEvent.Started("t2")), surface.delivered.map { it.event })
        assertEquals(DeskTaskView("t2", "Track a parcel", DeskTaskPhase.Running, null, null, startedAt = 0L), desk.active.value.single())
    }

    
    @Test
    fun startingTaskIsNotShownAsQueued() = runTest {
        val state = port.add("t1")
        val desk = desk()
        desk.track("t1", "Look at the Settings home page")
        runCurrent()
        assertEquals(DeskTaskView("t1", "Look at the Settings home page", DeskTaskPhase.Running, null, null, startedAt = 0L), desk.active.value.single())

        state.value = running()
        runCurrent()
        assertEquals(DeskTaskPhase.Running, desk.active.value.single().state)
    }

    
    @Test
    fun tracksOnlyTasksItFollows() = runTest {
        port.add("t1")
        val desk = desk()
        assertFalse(desk.tracks("t1"))
        desk.track("t1", "Look at the Settings home page")
        desk.track("nope", "Unknown")
        assertTrue(desk.tracks("t1"))
        assertFalse(desk.tracks("nope"))
    }

    
    @Test
    fun idleTaskWithAQueuePositionIsQueued() = runTest {
        port.add("t2")
        port.positions["t2"] = 2
        val desk = desk()
        desk.track("t2", "Track a parcel")
        runCurrent()
        assertEquals(DeskTaskView("t2", "Track a parcel", DeskTaskPhase.Queued, null, 2), desk.active.value.single())
    }

    @Test
    fun restoreResubscribesRunningTasks() = runTest {
        val live = port.add("t1", running("Open Calendar"))
        port.add("t2", TaskState.Succeeded("Found"))
        port.add("t3", TaskState.Failed("No network", FailKind.GaveUp))
        val entries = listOf(
            DeskTaskEntry("t1", "Book a meeting room", "Book a meeting room for me", 1),
            DeskTaskEntry("t2", "Track a parcel", "Track a parcel", 2),
            DeskTaskEntry("t3", "Check the weather", "Tomorrow's weather", 3),
        )
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.restore(entries)
        runCurrent()

        assertEquals(
            listOf(DeskTaskPhase.Running, DeskTaskPhase.Done, DeskTaskPhase.Failed),
            desk.active.value.map { it.state },
        )
        assertEquals(listOf("t1", "t2", "t3"), desk.active.value.map { it.taskId })
        assertTrue(surface.delivered.isEmpty())
        assertTrue(sink.recorded.isEmpty())
        assertEquals(entries, ledger.all())

        live.value = TaskState.WaitingInput("What time should I book?")
        runCurrent()
        assertEquals(listOf(DeskReport(DeskEvent.NeedsAnswer("t1", "What time should I book?", null), "Book a meeting room")), surface.delivered)
    }

    @Test
    fun trackingATaskThatAlreadyEndedStillReportsItsResult() = runTest {
        port.add("t1", TaskState.Failed("No network", FailKind.GaveUp))
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "Check the weather")
        runCurrent()

        assertEquals(listOf(DeskReport(DeskEvent.Failed("t1", "No network"), "Check the weather")), surface.delivered)
        assertEquals(DeskTaskPhase.Failed, desk.active.value.single().state)
    }

    @Test
    fun trackingTheSameTaskTwiceSubscribesOnce() = runTest {
        val state = port.add("t1")
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "Book a meeting room")
        desk.track("t1", "Book a meeting room")
        runCurrent()
        state.value = TaskState.WaitingInput("What time should I book?")
        runCurrent()

        assertEquals(1, surface.delivered.size)
        assertEquals(1, desk.active.value.size)
        assertTrue(ledger.all().isEmpty())
    }

    private fun confirmation() = ConfirmationRequest(IrrevAction.order, target = "Meeting room", content = "Ten", amount = null, app = "calendar")
}
