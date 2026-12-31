package com.shlok.ezer.voicecall

import com.shlok.ezer.voicecall.VoiceCallFeedItem.Said
import com.shlok.ezer.voicecall.VoiceCallFeedItem.Speaker
import com.shlok.ezer.voicecall.VoiceCallFeedItem.Task
import com.shlok.ezer.core.engine.frontdesk.DeskStep
import com.shlok.ezer.core.engine.frontdesk.DeskTaskPhase
import com.shlok.ezer.core.engine.frontdesk.DeskTaskView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCallFeedTest {

    private fun VoiceCallFeed.said() = items.value.filterIsInstance<Said>().map { Triple(it.speaker, it.text, it.partial) }

    @Test fun `partial user speech is replaced in place and settles on final`() {
        val feed = VoiceCallFeed()
        feed.onUser("help me", isFinal = false)
        feed.onUser("check weather for me", isFinal = false)
        assertEquals(listOf(Triple(Speaker.User, "check weather for me", true)), feed.said())
        feed.onUser("check weather for me.", isFinal = true)
        assertEquals(listOf(Triple(Speaker.User, "check weather for me.", false)), feed.said())
        feed.onUser("set another alarm", isFinal = true)
        assertEquals(2, feed.items.value.size)
    }

    @Test fun `assistant draft grows in one bubble and an interruption keeps what was said`() {
        val feed = VoiceCallFeed()
        feed.onUser("weather", isFinal = true)
        feed.onAssistantDraft("OK,")
        feed.onAssistantDraft("OK,I look")
        assertEquals(Triple(Speaker.Ezer, "OK,I look", true), feed.said().last())
        feed.onAssistant("OK,I look")
        assertEquals(Triple(Speaker.Ezer, "OK,I look", false), feed.said().last())
        feed.onAssistantDraft("cloudy tomorrow")
        assertEquals("a new segment after an interruption starts a new line", 3, feed.items.value.size)
    }

    @Test fun `blank text is ignored`() {
        val feed = VoiceCallFeed()
        feed.onUser("  ", isFinal = true)
        feed.onAssistant("")
        assertTrue(feed.items.value.isEmpty())
    }

    private fun view(
        id: String,
        phase: DeskTaskPhase,
        line: String?,
        steps: List<String> = emptyList(),
    ) = DeskTaskView(id, "title $id", phase, line, null, steps = steps.map { DeskStep(it, 0L) })

    @Test fun `each desk task gets one card that collects its progress`() {
        val feed = VoiceCallFeed()
        feed.onTasks(listOf(view("old", DeskTaskPhase.Done, "finished last time"), view("t0", DeskTaskPhase.Running, "open calendar")))
        assertEquals(listOf("t0"), feed.items.value.filterIsInstance<Task>().map { it.taskId })
        feed.onTasks(
            listOf(
                view("old", DeskTaskPhase.Done, "finished last time"),
                view("t0", DeskTaskPhase.Running, "read the schedule", listOf("open calendar", "read the schedule")),
                view("t1", DeskTaskPhase.Queued, null),
            ),
        )
        var cards = feed.items.value.filterIsInstance<Task>()
        assertEquals(listOf("t0", "t1"), cards.map { it.taskId })
        assertEquals(listOf("open calendar", "read the schedule"), cards[0].steps)
        assertTrue(cards[1].running)
        feed.onTasks(listOf(view("t0", DeskTaskPhase.Done, "Done", listOf("open calendar", "read the schedule")), view("t1", DeskTaskPhase.Running, "open weather")))
        cards = feed.items.value.filterIsInstance<Task>()
        assertEquals(listOf("open calendar", "read the schedule", "Done"), cards[0].steps)
        assertFalse(cards[0].running)
        assertEquals("title t0", cards[0].title)
        assertEquals(listOf("open weather"), cards[1].steps)
        assertEquals("the same task does not open a duplicate card", 2, cards.size)
    }

    @Test fun `a new call starts empty and a task that ended before it gets no card`() {
        val feed = VoiceCallFeed()
        assertTrue(feed.items.value.isEmpty())
        feed.onTasks(listOf(view("old", DeskTaskPhase.Done, "booked")))
        assertTrue(feed.items.value.isEmpty())
        feed.onTasks(listOf(view("old", DeskTaskPhase.Done, "booked"), view("t1", DeskTaskPhase.Running, "open weather")))
        assertEquals(listOf("t1"), feed.items.value.filterIsInstance<Task>().map { it.taskId })
    }

    @Test fun `every step of the full history is kept`() {
        val feed = VoiceCallFeed()
        feed.onTasks(listOf(view("t0", DeskTaskPhase.Running, "b", steps = listOf("a", "b"))))
        feed.onTasks(
            listOf(
                view(
                    "t0", DeskTaskPhase.Running, "f",
                    steps = listOf("a", "b", "c", "d", "e", "f"),
                ),
            ),
        )
        val task = feed.items.value.single() as Task
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), task.steps)
    }

    @Test fun `a task first seen mid-run seeds its card with the steps it already has`() {
        val feed = VoiceCallFeed()
        feed.onTasks(listOf(view("t0", DeskTaskPhase.Running, "c", steps = listOf("a", "b", "c"))))
        val task = feed.items.value.single() as Task
        assertEquals(listOf("a", "b", "c"), task.steps)
    }

    @Test fun `a repeated update with no new lines adds no step`() {
        val feed = VoiceCallFeed()
        val snapshot = listOf(view("t0", DeskTaskPhase.Running, "open weather", steps = listOf("open weather")))
        feed.onTasks(snapshot)
        feed.onTasks(snapshot)
        val task = feed.items.value.single() as Task
        assertEquals(listOf("open weather"), task.steps)
        assertTrue(task.running)
    }

    @Test fun `the feed keeps only the latest items`() {
        val feed = VoiceCallFeed(maxItems = 3)
        repeat(5) { feed.onUser("no $it sentence", isFinal = true) }
        assertEquals(listOf("no 2 sentence", "no 3 sentence", "no 4 sentence"), feed.said().map { it.second })
    }
}
