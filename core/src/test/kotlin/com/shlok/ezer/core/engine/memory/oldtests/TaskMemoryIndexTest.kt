package com.shlok.ezer.core.engine.memory.oldtests

import com.shlok.ezer.core.engine.memory.*

import com.shlok.ezer.core.miniapp.PageValues
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskMemoryIndexTest {
    private fun task(
        id: String, goal: String = "Goal$id", conclusion: String = "Conclusion$id",
        apps: List<String> = emptyList(), sites: List<String> = emptyList(), createdAt: Long = 0L,
        labels: List<String> = emptyList(),
    ) = TaskMemory(id, goal, conclusion, apps, sites, createdAt, labels.map { TaskMemoryStep(0L, it, "Original$it") })

    @Test fun keywordMatchesGoalConclusionAndStepLabels() {
        val items = listOf(
            task("a", goal = "Buy medicine for Max"),
            task("b", conclusion = "Bought medicine for Max"),
            task("c", labels = listOf("Find the medicine shelf")),
            task("d", goal = "Book a hotel"),
        )
        val idx = TaskMemoryIndex(items)
        assertEquals(listOf("a", "b", "c"), idx.search("medicine", null, null, 10).map { it.id })
        assertEquals(listOf("d"), idx.search("hotel", null, null, 10).map { it.id })
    }

    @Test fun appFilterMatchesPackage() {
        val items = listOf(task("a", apps = listOf("com.example.store")), task("b", apps = listOf("com.whatsapp")))
        assertEquals(listOf("a"), TaskMemoryIndex(items).search("", "com.example.store", null, 10).map { it.id })
        assertEquals(emptyList<String>(), TaskMemoryIndex(items).search("", "com.none", null, 10).map { it.id })
    }

    @Test fun sinceKeepsOnlyNewerAndSortedNewestFirst() {
        val items = listOf(
            task("old", createdAt = 1_000L),
            task("mid", createdAt = 2_000L),
            task("new", createdAt = 3_000L),
        )
        val idx = TaskMemoryIndex(items)
        assertEquals(listOf("new", "mid"), idx.search("", null, 2_000L, 10).map { it.id })
        assertEquals(listOf("new", "mid", "old"), idx.search("", null, null, 10).map { it.id })
        assertEquals(listOf("new"), idx.search("", null, null, 1).map { it.id })
    }

    @Test fun hitKeepsCompactFields() {
        val m = task("a", goal = "Target", apps = listOf("com.x"), createdAt = 9L, labels = listOf("One", "Two"))
        val h = TaskMemoryIndex.hit(m)
        assertEquals("a", h.id)
        assertEquals(listOf("com.x"), h.apps)
        assertEquals(2, h.steps)
        assertEquals(9L, h.createdAt)
    }

    
    @Test fun keywordSpanningAPageValueStillMatches() {
        val stored = task("a", goal = "Check " + PageValues.mark("milk") + " price")
        assertEquals(listOf("a"), TaskMemoryIndex(listOf(stored)).search("Check milk", null, null, 10).map { it.id })
        assertEquals("Check " + PageValues.mark("milk") + " price", TaskMemoryRecorder.record("Check " + PageValues.mark("milk") + " price", listOf(
            com.shlok.ezer.core.run.record.RunEvent.Activity(1L, 1, "click", "tap"),
            com.shlok.ezer.core.run.record.RunEvent.Activity(2L, 2, "click", "tap"),
        ), 0L, "x")?.goal)
    }
}
