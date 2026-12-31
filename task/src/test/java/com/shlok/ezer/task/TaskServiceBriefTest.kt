package com.shlok.ezer.task

import com.shlok.ezer.core.engine.miniapp.PageValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TaskServiceBriefTest {
    @Test fun startCarriesBrief() {
        val extras = TaskService.startExtras("book a ticket tomorrow morning", conversationId = "c1", messageId = null, brief = "x").toMap()
        assertEquals("x", extras[TaskService.EXTRA_BRIEF])
        assertEquals("book a ticket tomorrow morning", extras[TaskService.EXTRA_GOAL])
        assertEquals("c1", extras[TaskService.EXTRA_CONVERSATION])
        assertFalse(TaskService.EXTRA_MESSAGE_ID in extras)
        val plain = TaskService.startExtras("book tickets", conversationId = null, messageId = null, brief = null).toMap()
        assertFalse(TaskService.EXTRA_BRIEF in plain)
        assertFalse(TaskService.EXTRA_CONVERSATION in plain)
    }

    
    @Test fun onlyPageAsksCarryPageValueMarks() {
        val asked = "check up " + PageValues.mark("milk")
        assertEquals("check up milk", TaskService.startExtras(asked, "c1", null, brief = asked).toMap()[TaskService.EXTRA_GOAL])
        assertEquals("check up milk", TaskService.startExtras(asked, "c1", null, brief = asked).toMap()[TaskService.EXTRA_BRIEF])
        assertEquals(asked, TaskService.startExtras(asked, "c1", null, null, fromPage = true).toMap()[TaskService.EXTRA_GOAL])
    }
}
