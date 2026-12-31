package com.shlok.ezer.core.engine.frontdesk.oldtests

import com.shlok.ezer.core.engine.frontdesk.*

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskBoardTest {
    private fun steps(vararg s: String) = s.map { DeskStep(it, 0L) }

    @Test
    fun rendersEachPhaseOnItsOwnLine() {
        val views = listOf(
            DeskTaskView("t1", "Book a meeting room", DeskTaskPhase.Running, "Find the event", null, steps = steps("Open Calendar", "Find the event")),
            DeskTaskView("t2", "Track a parcel", DeskTaskPhase.Queued, null, 2),
            DeskTaskView("t3", "Order food", DeskTaskPhase.NeedsYou, "Which room should I book?", null, steps = steps("a", "b", "Which room should I book?")),
            DeskTaskView("t4", "Call a ride", DeskTaskPhase.Done, "Booked room A", null, steps = steps("Calling a ride", "Booked room A")),
            DeskTaskView("t5", "Buy tickets", DeskTaskPhase.Failed, "All meeting rooms are full", null),
            DeskTaskView("t6", "Send an email", DeskTaskPhase.Cancelled, null, null),
        )
        assertEquals(
            listOf(
                "- task_id t1 · Book a meeting room · running · Open Calendar → Find the event",
                "- task_id t2 · Track a parcel · queued (position 2)",
                "- task_id t3 · Order food · needs_you · a → b → Which room should I book?",
                "- task_id t4 · Call a ride · done · Booked room A",
                "- task_id t5 · Buy tickets · failed · All meeting rooms are full",
                "- task_id t6 · Send an email · cancelled",
            ).joinToString("\n"),
            DeskBoard.render(views),
        )
    }

    @Test
    fun whatTheTaskIsWaitingOnIsListedInFull() {
        val question = "The mini app is ready (t27e-pickup code, version 1). Only you can turn on the notification source: open the mini app, tap \"Data sources\" in the menu, turn on \"Pickup code notifications\", then tap \"Grant notification access\" to give Ezer notification access. Go do it now?"
        val asking = DeskTaskView("t1", "Pickup code", DeskTaskPhase.NeedsYou, deskLine(question), null, steps = steps(*listOfNotNull(deskLine(question)).toTypedArray()),
            need = DeskNeed(question, listOf("Do it now", "Not now")))
        val board = DeskBoard.render(listOf(asking))!!
        assertTrue(board, "waiting on the user for: $question (options: Do it now | Not now)" in board)
        val takeover = DeskTaskView("t2", "Pay", DeskTaskPhase.NeedsYou, "Needs your own confirmation", null, need = DeskNeed("You need to confirm the payment yourself on the \"Pay\" page", action = ActionKind.Takeover))
        assertTrue(DeskBoard.render(listOf(takeover))!!.endsWith("waiting on the user for: You need to confirm the payment yourself on the \"Pay\" page"))
    }

    @Test
    fun runningWithoutRecentFallsBackToLine() {
        assertEquals(
            "- task_id t1 · Book a meeting room · running · Open Calendar",
            DeskBoard.render(listOf(DeskTaskView("t1", "Book a meeting room", DeskTaskPhase.Running, "Open Calendar", null))),
        )
    }

    @Test
    fun tasksHeadingPointsToTaskCard() {
        assertTrue(DeskBackground.TASKS_HEADING.contains("task card"))
    }

    @Test
    fun memoryLookedUpOncePerUserText() = runBlocking {
        var views = listOf(DeskTaskView("t1", "Book a meeting room", DeskTaskPhase.Running, null, null))
        val asked = mutableListOf<String>()
        val background = deskBackground({ views }, { asked += it; "Memory ${asked.size}" })
        val first = background.render("Book me a table")!!
        views = listOf(DeskTaskView("t1", "Book a meeting room", DeskTaskPhase.Done, "Booked", null))
        val second = background.render("Book me a table")!!
        assertEquals(listOf("Book me a table"), asked)
        assertTrue(first.contains("Memory 1") && second.contains("Memory 1"))
        assertTrue(second.contains("· done · Booked"))
        assertTrue(background.render("What time?")!!.contains("Memory 2"))
        assertEquals(listOf("Book me a table", "What time?"), asked)
    }

    @Test
    fun queuedWithoutKnownPositionSaysQueued() {
        assertEquals("- task_id t1 · Track a parcel · queued", DeskBoard.render(listOf(DeskTaskView("t1", "Track a parcel", DeskTaskPhase.Queued, null, null))))
    }

    @Test
    fun emptyBoardIsNull() {
        assertNull(DeskBoard.render(emptyList()))
    }

    @Test
    fun backgroundJoinsBoardAndMemory() = runBlocking {
        val views = listOf(DeskTaskView("t1", "Book a meeting room", DeskTaskPhase.Running, null, null))
        val asked = mutableListOf<String>()
        val both = deskBackground({ views }, { asked += it; "Likes a window seat" }).render("Book me a table")!!
        assertEquals(listOf("Book me a table"), asked)
        assertEquals(
            DeskBackground.TASKS_HEADING + "\n- task_id t1 · Book a meeting room · running\n\n" + DeskBackground.MEMORY_HEADING + "\nLikes a window seat",
            both,
        )
        assertEquals(DeskBackground.MEMORY_HEADING + "\nLikes a window seat", deskBackground({ emptyList() }, { "Likes a window seat" }).render("x"))
        assertNull(deskBackground({ emptyList() }, { null }).render("x"))
        assertNull(deskBackground({ emptyList() }, { " " }).render("x"))
    }

    @Test
    fun failingMemoryLeavesBoard() = runBlocking {
        val views = listOf(DeskTaskView("t1", "Book a meeting room", DeskTaskPhase.Running, null, null))
        assertEquals(
            DeskBackground.TASKS_HEADING + "\n- task_id t1 · Book a meeting room · running",
            deskBackground({ views }, { error("index broken") }).render("Book me a table"),
        )
    }

    @Test
    fun noMemoryLookupWithoutUserWords() = runBlocking {
        var asked = false
        assertNull(deskBackground({ emptyList() }, { asked = true; "x" }).render(""))
        assertEquals(false, asked)
    }
}
