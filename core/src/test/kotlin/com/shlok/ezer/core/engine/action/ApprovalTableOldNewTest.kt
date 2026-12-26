package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Approval
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.ApprovalPolicy
import com.shlok.ezer.core.action.ApprovalSettings
import com.shlok.ezer.core.action.Risk
import com.shlok.ezer.core.action.TaskApproval
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The present table and the new one, side by side over every combination. */
class ApprovalTableOldNewTest {
    private val question = ConfirmationRequest(IrrevAction.other, "", "x", null, "ezer:task")
    private val flags = listOf(false, true)
    private val runs = RunOrigin.entries.flatMap { o -> Attendance.entries.flatMap { a -> flags.flatMap { g -> flags.map { p -> RunProvenance(o, a, g, p) } } } }
    private val risks = ActionRisk.entries.flatMap { l -> flags.flatMap { pay -> flags.flatMap { ask -> flags.map { quiet ->
        Risk(l, pay, question.takeIf { ask }, quiet)
    } } } }

    /** A group chat is never the owner on the phone. No run is like that today; if one ever is, it gets less freedom, not more. */
    private fun odd(run: RunProvenance) = run.origin == RunOrigin.Ui && run.groupChat

    private fun each(check: (Risk, RunProvenance, ApprovalMode) -> Unit) {
        for (risk in risks) for (run in runs) for (mode in ApprovalMode.entries) check(risk, run, mode)
    }

    @Test fun `with everything known both decide the same`() = each { risk, run, mode ->
        val old = ApprovalPolicy.decide(risk, run, mode)
        val new = ApprovalTable.decide(Stakes(risk), run, mode)
        if (!(odd(run) && new != Approval.Allow)) assertEquals("$risk $run $mode", old, new)
    }

    @Test fun `the mode of a run is the same`() {
        for (run in runs) for (mode in ApprovalMode.entries) {
            val old = ApprovalPolicy.modeOf(mode, run)
            val new = ApprovalTable.modeFor(mode, run)
            // The present table calls the freest mode by its name here and decides by the one below it all the same.
            if (odd(run) || mode == ApprovalMode.Autonomous && !ApprovalPolicy.byUser(run)) assertTrue("$run $mode", new <= maxOf(old, ApprovalMode.Balanced) && new != ApprovalMode.Autonomous) else assertEquals("$run $mode", old, new)
        }
    }

    @Test fun `what a tool says about itself is judged the same`() {
        for (risk in risks + null) for (words in flags) {
            val old = ApprovalPolicy.declared(risk, question.takeIf { words })
            val new = ApprovalTable.declared(risk, words)
            // Whatever has words reaches out. Which of the outward levels it is only counts for tasks of others, where the words never counted.
            assertEquals("$risk $words", old?.level?.outward, new?.level?.outward)
            assertEquals("$risk $words", old?.copy(ask = null, level = ActionRisk.Read), new?.copy(ask = null, level = ActionRisk.Read))
        }
    }

    @Test fun `a helper is as free as before in every mode of its parent`() {
        for (run in runs) for (mode in ApprovalMode.entries) {
            val parent = ApprovalSettings { mode }
            val old = ApprovalPolicy.inherited(parent, run).mode()
            if (!odd(run)) assertEquals("$run $mode", if (ApprovalPolicy.byUser(run)) old else minOf(old, ApprovalMode.Balanced), HelperMode(parent, run).mode())
        }
    }

    @Test fun `a task follows the setting as before`() {
        for (start in ApprovalMode.entries) for (later in ApprovalMode.entries) {
            var now = start
            val old = TaskApproval { now }
            val new = TaskMode { now }
            now = later
            assertEquals("$start $later", listOf(old.mode(), old.asksFirst, old.previews), listOf(new.mode(), new.asksFirst, new.previews))
        }
    }

    @Test fun `a saved name is read as before`() {
        for (name in ApprovalMode.entries.map { it.name } + listOf(null, "", "ask", "Free")) assertEquals(ApprovalMode.saved(name), savedMode(name))
    }

    /** What could not be found out never makes a step freer. */
    @Test fun `unsure and lasting steps are only ever judged stricter`() {
        fun free(a: Approval) = a == Approval.Allow
        each { risk, run, mode ->
            val plain = ApprovalTable.decide(Stakes(risk), run, mode)
            for (unsure in flags) for (stays in flags) {
                val now = ApprovalTable.decide(Stakes(risk, unsure, stays), run, mode)
                assertTrue("$risk $run $mode", free(plain) || !free(now))
                if (unsure) assertTrue("$risk $run $mode", !free(now))
                if (stays && ApprovalTable.modeFor(mode, run) == ApprovalMode.Preview) assertEquals(Approval.Preview, now)
            }
        }
    }

    @Test fun `money is never let through without a yes`() = each { risk, run, mode ->
        if (risk.payment) for (unsure in flags) assertTrue(ApprovalTable.decide(Stakes(risk, unsure), run, mode) != Approval.Allow)
    }
}
