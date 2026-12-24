package com.shlok.ezer.task

import com.shlok.ezer.core.run.record.RunEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentRunsTest {
    @Test fun everyStepHasItsTimeAndWordsStayOut() {
        val text = RecentRuns.timings(
            listOf(
                RunEvent.State(1_000, "Running", "write to Ana"),
                RunEvent.Batch(1_250, step = 2, total = 5, stopped = false, reason = null),
                RunEvent.TaskEnded(1_900, "done", "sent hello to Ana"),
            ),
        )
        val lines = text.trim().lines()
        assertEquals(3, lines.size)
        assertTrue(text, "at 0 ms  after 0 ms" in lines[0] && "name=Running" in lines[0])
        assertTrue(text, "at 250 ms  after 250 ms" in lines[1] && "step=2" in lines[1])
        assertTrue(text, "at 900 ms  after 650 ms" in lines[2] && "outcome=done" in lines[2])
        assertFalse(text, "Ana" in text)
    }

    @Test fun anEmptyTaskSaysSo() = assertEquals("Nothing was recorded.\n", RecentRuns.timings(emptyList()))
}
