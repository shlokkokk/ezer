package com.shlok.ezer.chat.ui

import com.shlok.ezer.chat.ChatReduce
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.engine.frontdesk.DeskTaskPhase
import com.shlok.ezer.core.engine.frontdesk.DeskTaskView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeskTaskItemsTest {
    private val exchanges = listOf(
        Turn("book Japanese food for me,then check the exchange rate", "good,both handed off to later.", DeskTurn.STATUS, deskTasks = listOf("c1", "c2")),
        Turn("", "book Japanese food:all set", DeskTurn.REPORT_STATUS, deskTasks = listOf("c1")),
        Turn("look at tomorrow's weather", "good.", DeskTurn.STATUS, deskTasks = listOf("c3")),
    ).map(ChatReduce::fromTurn)

    @Test fun listsEveryDispatchedTaskNewestFirstWithItsWords() {
        val items = deskTaskItems(exchanges, emptyList())
        assertEquals(listOf("c3", "c2", "c1"), items.map { it.taskId })
        assertEquals("look at tomorrow's weather", items[0].goal)
        assertEquals("book Japanese food for me,then check the exchange rate", items[2].goal)
        assertNull(items[0].view)
    }

    @Test fun activeTasksCarryTheirViewAndOwnWords() {
        val view = DeskTaskView("c2", "check the rate", DeskTaskPhase.Running, line = null, position = null, goal = "check the US dollar exchange rate")
        val late = DeskTaskView("c9", "dispatched elsewhere", DeskTaskPhase.Queued, line = null, position = 1)
        val items = deskTaskItems(exchanges, listOf(view, late))
        assertEquals(listOf("c9", "c3", "c2", "c1"), items.map { it.taskId })
        assertEquals(view, items[2].view)
        assertEquals("check the US dollar exchange rate", items[2].goal)
        assertEquals("", items[0].goal)
    }
}
