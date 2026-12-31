package com.shlok.ezer.core.run.record

import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.ApprovalSettings
import com.shlok.ezer.core.engine.action.ApprovalPolicy
import com.shlok.ezer.core.engine.action.PREVIEWED
import com.shlok.ezer.core.engine.action.TaskApproval
import com.shlok.ezer.core.engine.assembly.knownTools
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HelperStepsTest {
    private val task = mutableListOf<RunEvent>()
    private val helper = HelperSteps(object : RunSink { override fun event(e: RunEvent) { task += e } })

    private fun allowed(step: Int) = RunEvent.Approval(1, step, "model", "web_tap", "submit", "Post", "External", false, "allowed")
    private fun result(step: Int, ok: Boolean) = RunEvent.ToolResult(2, step, "web_tap", """{"ok":$ok}""", true, null)

    @Test fun whatAHelperSentIsInTheReceiptOfTheTask() {
        for (e in listOf(allowed(1), result(1, true), allowed(2), result(2, false), allowed(3))) helper.event(e)
        val line = Receipt.of(task, knownTools()).lines.single()
        assertEquals(listOf(Receipt.Kind.Submitted, Receipt.Result.Done, "Post"), listOf(line.kind, line.result, line.what))
    }

    @Test fun itsOtherStepsStayWithIt() {
        helper.event(RunEvent.TaskStarted(1, "part", "m"))
        helper.event(result(1, true))
        assertTrue(task.isEmpty())
        helper.event(RunEvent.Confirmation(1, "submit", null, "Post", null, PREVIEWED, "web_tap"))
        assertEquals(1, task.size)
    }

    @Test fun aHelperIsNeverFreerThanItsTask() {
        var now = ApprovalMode.Autonomous
        val parent: ApprovalSettings = TaskApproval { now }
        val here = ApprovalPolicy.inherited(parent, RunProvenance())
        assertEquals(ApprovalMode.Autonomous, here.mode())
        now = ApprovalMode.Preview
        assertEquals(ApprovalMode.Preview, here.mode())
        assertEquals("A plan asks instead", ApprovalMode.Ask, ApprovalPolicy.inherited(parent, RunProvenance(RunOrigin.Trigger)).mode())
        val child = RunProvenance(RunOrigin.Child, ownerParent = true)
        assertEquals(ApprovalMode.Preview, ApprovalPolicy.modeOf(here.mode(), child))
        assertEquals(ApprovalMode.Ask, ApprovalPolicy.modeOf(ApprovalMode.Preview, RunProvenance(RunOrigin.Child, ownerParent = false)))
    }
}
