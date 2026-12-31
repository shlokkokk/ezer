package com.shlok.ezer.core.engine.memory.oldtests

import com.shlok.ezer.core.engine.memory.*

import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.run.record.RunEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskMemoryRecorderTest {
    private fun act(step: Int, kind: String, label: String, target: String? = null, outward: Boolean = false, atMs: Long = step * 100L) =
        RunEvent.Activity(atMs, step, kind, label, target = target, outward = outward)

    private fun read(step: Int, text: String, place: Place? = null) =
        RunEvent.Observed(step * 100L, step, text, kind = ObsKind.Read.wire, place = place)

    @Test fun skipsFragmentsThatNeverActed() {
        val events: List<RunEvent> = listOf(read(1, "One screen", Place.app("com.x")))
        assertNull(TaskMemoryRecorder.record("Look", events, 0L, "id"))
    }

    @Test fun recordsGoalConclusionAppsSitesAndSteps() {
        val events: List<RunEvent> = listOf(
            read(1, "Order page", Place.app("com.example.store")),
            act(1, "observe", "list_elements", target = "com.example.store"),
            read(2, "Shipping address filled in", Place.site("example.com")),
            act(2, "click", "tap", target = "com.example.store", outward = true),
            RunEvent.OutcomeJudged(500L, "done", "Order placed"),
        )
        val m = TaskMemoryRecorder.record(
            "Place an order on Amazon", events, now = 9_000L, id = "r1",
            label = { "Tool: $it" }, appLabel = { "App: $it" },
        )!!
        assertEquals("r1", m.id)
        assertEquals("Place an order on Amazon", m.goal)
        assertEquals("Done: Order placed", m.conclusion)
        assertEquals(listOf("com.example.store"), m.apps)
        assertEquals(listOf("example.com"), m.sites)
        assertEquals(9_000L, m.createdAt)
        assertEquals(2, m.steps.size)
        assertTrue(m.steps[0].label.contains("Tool: list_elements"))
        assertTrue(m.steps[0].label.contains("App: com.example.store"))
        assertEquals("Order page", m.steps[0].detail)
        assertEquals("Shipping address filled in", m.steps[1].detail)
    }

    @Test fun conclusionFallsBackToTaskEnded() {
        val events: List<RunEvent> = listOf(
            act(1, "click", "tap", target = "com.x"),
            RunEvent.TaskEnded(400L, "failed", "Button not found"),
        )
        assertEquals("Failed: Button not found", TaskMemoryRecorder.record("Try it", events, 0L, "id")!!.conclusion)
    }

    @Test fun sitesFromSitePrefixedTargetsAndObservedPlace() {
        val events: List<RunEvent> = listOf(
            act(1, "observe", "browse", target = "Site example.org"),
            read(1, "Page", Place.site("other.net")),
            act(2, "submit", "send", target = "Site example.org"),
        )
        val m = TaskMemoryRecorder.record("Check a site", events, 0L, "id")!!
        assertEquals(listOf("example.org", "other.net"), m.sites)
    }

    @Test fun goalAndConclusionAreClipped() {
        val longGoal = "w".repeat(500)
        val events: List<RunEvent> = listOf(act(1, "click", "tap", target = "com.x"), RunEvent.OutcomeJudged(1L, "done", "OK"))
        val m = TaskMemoryRecorder.record(longGoal, events, 0L, "id")!!
        assertTrue(m.goal.length <= 121)
    }
}
