package com.shlok.ezer.core.run

import org.junit.Assert.assertEquals
import org.junit.Test

class RunStoreTest {
    @Test fun recoveryMarksOnlyUnfinishedRunsAndNeverRestartsThem() {
        val store = MemoryRunStore()
        val running = StoredRun(RunId("a"), "thread", "send a note", RunPhase.Running, roundInProgress = true)
        val completed = StoredRun(RunId("b"), "thread", "read a file", RunPhase.Ended, reply = "done")
        store.save(running)
        store.save(completed)

        assertEquals(listOf(running), store.interruptUnfinished())
        assertEquals(RunPhase.Interrupted, store.get(running.id)?.phase)
        assertEquals(completed, store.get(completed.id))
        assertEquals(emptyList<StoredRun>(), store.interruptUnfinished())
    }

    @Test fun queuedScheduledRunsAreLeftForTheSchedulerOnEveryInterruptPath() {
        val store = MemoryRunStore()
        val queuedPlan = StoredRun(RunId("q"), "thread", "check weather", RunPhase.Queued, triggerWindowKey = "plan:1")
        val startedPlan = StoredRun(RunId("s"), "thread", "check weather", RunPhase.Running, triggerWindowKey = "plan:2")
        val queuedChat = StoredRun(RunId("c"), "thread", "send a note", RunPhase.Queued)
        listOf(queuedPlan, startedPlan, queuedChat).forEach(store::save)

        assertEquals(setOf(startedPlan.id, queuedChat.id), store.interruptUnfinished().map { it.id }.toSet())
        assertEquals(RunPhase.Queued, store.get(queuedPlan.id)?.phase)
    }

    @Test fun newScheduledRunTakesOverTheNeverStartedRecordOfItsWindow() {
        val store = MemoryRunStore()
        val handoff = StoredRun(RunId("handoff"), "thread", "check weather", RunPhase.Queued, triggerWindowKey = "plan:1")
        val otherPlan = handoff.copy(id = RunId("other"), triggerWindowKey = "plan:2")
        listOf(handoff, otherPlan).forEach(store::save)
        store.save(otherPlan.copy(goal = "updated"))
        assertEquals(RunPhase.Queued, store.get(handoff.id)?.phase)

        val started = StoredRun(RunId("run"), "thread", "check weather", RunPhase.Preparing, triggerWindowKey = "plan:1")
        store.save(started)

        assertEquals(listOf(otherPlan.copy(goal = "updated"), started), store.all())
    }
}
