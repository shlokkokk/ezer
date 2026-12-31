package com.shlok.ezer.core.action

import com.shlok.ezer.core.engine.action.TaskApproval
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskApprovalTest {
    @Test fun stricterCountsAtOnceAndLooserOnlyFromTheNextTask() {
        var now = ApprovalMode.Balanced
        val task = TaskApproval { now }
        now = ApprovalMode.Autonomous
        assertEquals(ApprovalMode.Balanced, task.mode())
        now = ApprovalMode.Ask
        assertEquals(ApprovalMode.Ask, task.mode())
        now = ApprovalMode.Autonomous
        assertEquals("Never looser than at the start", ApprovalMode.Balanced, task.mode())
        assertEquals(ApprovalMode.Autonomous, TaskApproval { now }.mode())
    }

    @Test fun modesGoFromAskingMostToAskingLeast() =
        assertEquals(listOf("Preview", "Ask", "Balanced", "Autonomous"), ApprovalMode.entries.map { it.name })
}
