package com.shlok.ezer.frontdesk

import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.frontdesk.DispatchOutcome
import com.shlok.ezer.task.TaskCapacity
import com.shlok.ezer.task.TaskCenterState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class AppDeskTaskPortTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeRun(override val conversationId: String, initial: TaskState, override val key: String = "run-$conversationId") : DeskRun {
        val flow = MutableStateFlow(initial)
        override val state: StateFlow<TaskState> get() = flow
        val steered = mutableListOf<String>()
        val answered = mutableListOf<String>()
        var cancelled = false
        var rid: String? = null
        override val runId: String? get() = rid
        override fun steer(words: String): Boolean { steered += words; return true }
        override fun answer(words: String) { answered += words }
        override fun cancel() { cancelled = true }
    }

    private data class Start(val words: String, val conversationId: String, val brief: String?)

    private inner class Rig(
        scope: TestScope, limit: Int = 2, timeoutMs: Long = 60_000,
        carryResult: (String, String) -> List<Pair<String, Long>> = { _, _ -> emptyList() },
    ) {
        val store = ConversationStore(tmp.newFolder())
        val runs = MutableStateFlow<List<DeskRun>>(emptyList())
        val starts = mutableListOf<Start>()
        val port = AppDeskTaskPort(store, runs, { runs.value }, { w, c, b -> starts += Start(w, c, b) }, { limit },
            scope.backgroundScope, { "not started" }, { "interrupted" }, timeoutMs, carryResult = carryResult)
    }

    @Test fun closingNoteWaitsForTheNoteOfThatRun() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val runs = MutableStateFlow<List<DeskRun>>(emptyList())
        val closing = MutableStateFlow<Set<String>>(emptySet())
        val port = AppDeskTaskPort(store, runs, { runs.value }, { _, _, _ -> }, { 2 }, backgroundScope, { "not started" }, { "interrupted" }, closing = closing)
        val stopped = (port.dispatch("compare prices", "", "p") as DispatchOutcome.Started).taskId
        val failed = (port.dispatch("book tickets", "", "p") as DispatchOutcome.Started).taskId
        val a = FakeRun(stopped, TaskState.Running(1, "")).also { it.rid = "r1" }
        val b = FakeRun(failed, TaskState.Running(1, "")).also { it.rid = "r2" }
        runs.value = listOf(a, b)
        runCurrent()
        store.append(stopped, Turn("an earlier turn", "earlier briefing", "cancelled", runId = "r0"))
        store.append(stopped, Turn("compare prices", com.shlok.ezer.core.engine.agent.context.Conversation.CANCELLED_OUTCOME, "cancelled", runId = "r1"))
        store.append(failed, Turn("book tickets", "no network\nalready signed in", "failed", runId = "r2"))
        closing.value = setOf(stopped)
        a.flow.value = TaskState.Cancelled
        b.flow.value = TaskState.Failed("no network", FailKind.Environment)
        runCurrent()
        val note = async { port.closingNote(stopped, TaskState.Cancelled) }
        runCurrent()
        assertFalse(note.isCompleted)
        store.updateTurn(stopped, "r1") { it.copy(outcome = "found results 3 house,prices not compared yet") }
        closing.value = emptySet()
        assertEquals("found results 3 house,prices not compared yet", note.await())
        assertEquals("already signed in", port.closingNote(failed, TaskState.Failed("no network", FailKind.Environment)))
        store.updateTurn(stopped, "r1") { it.copy(outcome = com.shlok.ezer.core.engine.agent.context.Conversation.CANCELLED_OUTCOME) }
        assertNull(port.closingNote(stopped, TaskState.Cancelled))
    }

    @Test fun dispatchCreatesLinkedChildAndStartsWithBrief() = runTest {
        val rig = Rig(this)
        val outcome = rig.port.dispatch("book a ticket for tomorrow morning", "user prefers window seats", "p")
        val child = (outcome as DispatchOutcome.Started).taskId
        assertEquals("p", rig.store.deskParent(child))
        assertEquals(listOf(Start("book a ticket for tomorrow morning", child, "user prefers window seats")), rig.starts)
        val second = rig.port.dispatch("check the forecast", "", "p") as DispatchOutcome.Started
        assertTrue(second.taskId != child)
        assertNull(rig.starts.last().brief)
    }

    @Test fun dispatchCarriesEarlierFilesIntoChild() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val starts = mutableListOf<Start>()
        val carried = mutableListOf<Pair<String, String>>()
        val port = AppDeskTaskPort(store, MutableStateFlow(emptyList()), { emptyList() }, { w, c, b -> starts += Start(w, c, b) }, { 2 },
            backgroundScope, { "not started" }, { "interrupted" }, carryFiles = { p, c -> carried += p to c; listOf("/workspace/inbox/a.pdf" to 2048L) })
        val child = (port.dispatch("check this PDF", "use pdf skill", "p") as DispatchOutcome.Started).taskId
        assertEquals(listOf("p" to child), carried)
        val brief = starts.single().brief!!
        assertTrue(brief.startsWith("use pdf skill\n\n$CARRIED_FILES"))
        assertTrue("/workspace/inbox/a.pdf" in brief)
    }

    @Test fun childrenJoinTheParentsProject() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val pid = java.util.UUID.randomUUID().toString()
        val port = AppDeskTaskPort(store, MutableStateFlow(emptyList()), { emptyList() }, { _, _, _ -> }, { 4 },
            backgroundScope, { "not started" }, { "interrupted" }, projectOf = { if (it == "p") pid else null })
        val plain = (port.dispatch("check the forecast", "", "p") as DispatchOutcome.Started).taskId
        val withFiles = (port.dispatchWithFiles("p") { "look at this file" } as DispatchOutcome.Started).taskId
        val elsewhere = (port.dispatch("check the forecast", "", "q") as DispatchOutcome.Started).taskId
        assertEquals(pid, store.projectId(plain))
        assertEquals(pid, store.projectId(withFiles))
        assertNull(store.projectId(elsewhere))
    }

    @Test fun noteIsPassedWhole() = runTest {
        val rig = Rig(this)
        val note = "a".repeat(5_000)
        rig.port.dispatch("check the forecast", note, "p")
        assertEquals(note, rig.starts.single().brief)
    }

    @Test fun resultFilesOfTheEarlierTaskAreCarriedIntoTheNewOne() = runTest {
        val carried = mutableListOf<Pair<String, String>>()
        val rig = Rig(this, carryResult = { source, child -> carried += source to child; listOf("/workspace/inbox/compare.md" to 8_400L) })
        val out = rig.port.dispatch("pick the cheapest one", "", "p", resultOf = "t1") as DispatchOutcome.Started
        assertEquals(listOf("t1" to out.taskId), carried)
        val brief = rig.starts.single().brief!!
        assertTrue(brief, brief.startsWith(CARRIED_RESULT_FILES))
        assertTrue(brief, "/workspace/inbox/compare.md" in brief)
    }

    @Test fun queuedWhenParallelLimitReached() = runTest {
        val rig = Rig(this, limit = 1)
        rig.runs.value = listOf(FakeRun("other", TaskState.Running(1, "Doing it")))
        val outcome = rig.port.dispatch("check the forecast", "", "p")
        assertEquals(DispatchOutcome.Queued((outcome as DispatchOutcome.Queued).taskId, 1), outcome)
        assertEquals(1, rig.port.queuePosition(outcome.taskId))
    }

    @Test fun startedWhileUnderTaskTotal() = runTest {
        val rig = Rig(this, limit = com.shlok.ezer.task.TaskCapacity.TOTAL)
        rig.runs.value = listOf(FakeRun("other", TaskState.Running(1, "Doing it")))
        assertTrue(rig.port.dispatch("check the forecast", "", "p") is DispatchOutcome.Started)
    }

    @Test fun unregisteredDispatchCountsTowardLimit() = runTest {
        val rig = Rig(this, limit = 1)
        assertTrue(rig.port.dispatch("check the forecast", "", "p") is DispatchOutcome.Started)
        assertEquals(1, (rig.port.dispatch("book tickets", "", "p") as DispatchOutcome.Queued).position)
    }

    @Test fun freshStateLimitIsTheTaskTotal() = runTest {
        val rig = Rig(this, limit = TaskCenterState(lowRam = false).parallelLimit.value.max)
        val first = rig.port.dispatch("check the forecast", "", "p")
        val second = rig.port.dispatch("book tickets", "", "p")
        assertTrue("first item:$first", first is DispatchOutcome.Started)
        assertTrue("second item:$second", second is DispatchOutcome.Started)
    }

    @Test fun freshStateLimitFollowsDeviceMemory() = runTest {
        for (lowRam in listOf(false, true)) {
            val rig = Rig(this, limit = TaskCenterState(lowRam).parallelLimit.value.max)
            repeat(TaskCapacity.max(lowRam)) {
                val outcome = rig.port.dispatch("check the forecast", "", "p")
                assertTrue("lowRam=$lowRam no ${it + 1} pcs:$outcome", outcome is DispatchOutcome.Started)
            }
            val extra = rig.port.dispatch("book tickets", "", "p")
            assertEquals("lowRam=$lowRam:$extra", 1, (extra as? DispatchOutcome.Queued)?.position)
        }
    }

    @Test fun stateFollowsRegisteredRunUntilTerminal() = runTest {
        val rig = Rig(this)
        val child = (rig.port.dispatch("check the forecast", "", "p") as DispatchOutcome.Started).taskId
        val state = rig.port.state(child)!!
        assertEquals(TaskState.Idle, state.value)
        val run = FakeRun(child, TaskState.Running(1, "open weather"))
        rig.runs.value = listOf(run)
        runCurrent()
        assertEquals(TaskState.Running(1, "open weather"), state.value)

        run.flow.value = TaskState.WaitingInput("which city?")
        assertTrue(rig.port.answer(child, "Shanghai"))
        assertEquals(listOf("Shanghai"), run.answered)
        assertFalse(rig.port.steer(child, "also check tomorrow"))

        run.flow.value = TaskState.Running(2, "check Shanghai")
        runCurrent()
        assertTrue(rig.port.steer(child, "also check tomorrow"))
        assertTrue(rig.port.cancel(child))
        assertTrue(run.cancelled)

        run.flow.value = TaskState.Succeeded("sunny")
        runCurrent()
        assertEquals(TaskState.Succeeded("sunny"), state.value)
        rig.runs.value = emptyList()
        assertFalse(rig.port.cancel(child))
    }

    @Test fun queuePositionFollowsServiceQueue() = runTest {
        val rig = Rig(this, limit = 1)
        val child = (rig.port.dispatch("check the forecast", "", "p") as DispatchOutcome.Started).taskId
        val queued = TaskState.Held(GateReason.queued("queueing"))
        rig.runs.value = listOf(FakeRun("a", TaskState.Running(1, "x")), FakeRun("b", queued), FakeRun(child, queued))
        assertEquals(2, rig.port.queuePosition(child))
        assertNull(rig.port.queuePosition("a"))
    }

    @Test fun neverRegisteredBecomesFailed() = runTest {
        val rig = Rig(this, timeoutMs = 1_000)
        val child = (rig.port.dispatch("check the forecast", "", "p") as DispatchOutcome.Started).taskId
        val state = rig.port.state(child)!!
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(TaskState.Failed("not started", FailKind.Environment), state.value)
    }

    @Test fun startFailureReportsFailedAndLeavesNoChild() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val port = AppDeskTaskPort(store, MutableStateFlow(emptyList()), { emptyList() }, { _, _, _ -> error("blocked") }, { 2 },
            backgroundScope, { "not started" }, { "interrupted" })
        assertEquals(DispatchOutcome.Failed("blocked"), port.dispatch("check the forecast", "", "p"))
    }

    @Test fun restoredChildUsesRecordedOutcome() = runTest {
        val rig = Rig(this)
        assertNull(rig.port.state("stranger"))
        rig.store.append("c1", Turn("check the forecast", "sunny", "succeeded"))
        rig.store.setDeskParent("c1", "p")
        assertEquals(TaskState.Succeeded("sunny"), rig.port.state("c1")!!.value)
        rig.store.append("c2", Turn("book tickets", "", "cancelled"))
        rig.store.setDeskParent("c2", "p")
        assertEquals(TaskState.Cancelled, rig.port.state("c2")!!.value)
    }

    @Test fun adoptedChildWithoutRunOrRecordIsInterruptedAtOnce() = runTest {
        val rig = Rig(this, timeoutMs = 1_000)
        rig.store.setDeskParent("c3", "p")
        val state = rig.port.state("c3")!!
        assertEquals(TaskState.Failed("interrupted", FailKind.Interrupted), state.value)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(TaskState.Failed("interrupted", FailKind.Interrupted), state.value)
    }

    @Test fun adoptedChildDoesNotHoldASlot() = runTest {
        val rig = Rig(this, limit = 1)
        rig.store.setDeskParent("c3", "p")
        rig.port.state("c3")
        assertTrue(rig.port.dispatch("check the forecast", "", "p") is DispatchOutcome.Started)
    }

    @Test fun followedTaskOfIsBoundToTheRunItMirrors() = runTest {
        val rig = Rig(this)
        val child = (rig.port.dispatch("check the forecast", "", "p") as DispatchOutcome.Started).taskId
        assertNull(rig.port.followedTaskOf("k1"))
        val first = FakeRun(child, TaskState.Running(1, "open weather"), key = "k1")
        rig.runs.value = listOf(first)
        runCurrent()
        assertEquals(child, rig.port.followedTaskOf("k1"))

        first.flow.value = TaskState.Succeeded("sunny")
        runCurrent()
        rig.runs.value = listOf(FakeRun(child, TaskState.Running(1, "check once more"), key = "k2"))
        runCurrent()
        assertNull(rig.port.followedTaskOf("k2"))
        assertNull(rig.port.followedTaskOf("nope"))
    }

    @Test fun adoptedChildIsBoundOnlyWhileItsRunIsLive() = runTest {
        val rig = Rig(this)
        rig.runs.value = listOf(FakeRun("c5", TaskState.Running(1, "Doing it"), key = "k5"))
        rig.store.setDeskParent("c5", "p")
        rig.store.setDeskParent("c6", "p")
        rig.store.append("c6", Turn("check the forecast", "sunny", "succeeded"))
        rig.port.state("c5")
        rig.port.state("c6")
        runCurrent()
        assertEquals("c5", rig.port.followedTaskOf("k5"))
        assertNull(rig.port.followedTaskOf("run-c6"))
    }

    @Test fun adoptedLiveChildIsCountedOnce() = runTest {
        val rig = Rig(this, limit = 2)
        rig.runs.value = listOf(FakeRun("c4", TaskState.Running(1, "Doing it")))
        rig.store.setDeskParent("c4", "p")
        assertEquals(TaskState.Running(1, "Doing it"), rig.port.state("c4")!!.value)
        assertTrue(rig.port.dispatch("check the forecast", "", "p") is DispatchOutcome.Started)
    }
    @Test fun dispatchWithFilesOpensTheChildFirstAndStartsAfterPrepare() = runTest {
        val rig = Rig(this)
        var prepared: String? = null
        val outcome = rig.port.dispatchWithFiles("p") { child ->
            prepared = child
            assertEquals("p", rig.store.deskParent(child))
            assertTrue(rig.starts.isEmpty())
            "read the contract\nAttachment:/workspace/inbox/a.pdf(1 B)"
        }
        val child = (outcome as DispatchOutcome.Started).taskId
        assertEquals(prepared, child)
        assertEquals(listOf(Start("read the contract\nAttachment:/workspace/inbox/a.pdf(1 B)", child, null)), rig.starts)
        assertTrue(rig.port.dispatch("check the forecast", "", "p") is DispatchOutcome.Started)
        assertTrue(rig.port.dispatch("book tickets", "", "p") is DispatchOutcome.Queued)
    }

    @Test fun dispatchWithFilesThatFailToPrepareLeaveNoChild() = runTest {
        val rig = Rig(this)
        var child: String? = null
        val outcome = rig.port.dispatchWithFiles("p") { child = it; null }
        assertTrue(outcome is DispatchOutcome.Failed)
        assertTrue(rig.starts.isEmpty())
        assertNull(rig.store.deskParent(child!!))
        val thrown = rig.port.dispatchWithFiles("p") { error("disk full") }
        assertEquals(DispatchOutcome.Failed("disk full"), thrown)
        assertTrue(rig.starts.isEmpty())
    }
}
