package com.shlok.ezer.core.action

import com.shlok.ezer.core.engine.action.ApprovalPolicy
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every combination the policy can be asked about, one line per kind of task. The files were read before they were accepted. */
class ApprovalTableTest {
    private val ask = ConfirmationRequest(IrrevAction.other, "10086", "Call 10086", null, "calls")

    private fun table(decide: (Risk, RunProvenance) -> Approval): String = buildString {
        appendLine("+ allowed, ? asked, x refused. Each group of four: plain, payment, with a question of its own, both.")
        appendLine("task".padEnd(WIDTH) + ActionRisk.entries.joinToString(" ") { it.name.take(4).padEnd(4) })
        for (origin in RunOrigin.entries) for (attendance in Attendance.entries) for (group in FLAGS) for (parent in FLAGS) {
            val run = RunProvenance(origin, attendance, group, parent)
            val name = listOfNotNull(origin.name, attendance.name, "group".takeIf { group }, "ownerParent".takeIf { parent }).joinToString(" ")
            appendLine(name.padEnd(WIDTH) + ActionRisk.entries.joinToString(" ") { level ->
                listOf(Risk(level), Risk(level, payment = true), Risk(level, ask = ask), Risk(level, payment = true, ask = ask)).joinToString("") {
                    when (decide(it, run)) { Approval.Allow -> "+"; Approval.Ask -> "?"; Approval.Deny -> "x"; Approval.Preview -> "p" }
                }
            })
        }
    }

    private fun check(name: String, actual: String) {
        val file = File("src/test/resources/approval/$name.txt")
        if (System.getProperty("ezer.updateSnapshots") == "true") { file.parentFile.mkdirs(); file.writeText(actual) }
        assertEquals("The rules of $name changed", file.readText(), actual)
    }

    /** Written down before there were modes. It must never change with them. */
    @Test fun balanced() = check("balanced", table { risk, run -> ApprovalPolicy.decide(risk, run) })

    @Test fun ask() = check("ask", table { risk, run -> ApprovalPolicy.decide(risk, run, ApprovalMode.Ask) })

    @Test fun autonomous() = check("autonomous", table { risk, run -> ApprovalPolicy.decide(risk, run, ApprovalMode.Autonomous) })

    /** What no mode may change, checked by its own rule and not by the files. */
    @Test fun noModeTouchesMoneyOrTheTasksOfOthers() = everyCase { risk, run ->
        val today = ApprovalPolicy.decide(risk, run)
        for (mode in ApprovalMode.entries) {
            val decided = ApprovalPolicy.decide(risk, run, mode)
            if (risk.payment || !run.ownerTask) assertTrue("$mode $run $risk", decided == today || mode == ApprovalMode.Preview && decided == Approval.Preview)
            if (run.origin != RunOrigin.Ui || run.attendance == Attendance.Unattended) {
                assertTrue("$mode gives $run more than today for $risk", today == Approval.Allow || decided != Approval.Allow)
            }
        }
    }

    /** Ask is never looser than today, and Autonomous never stricter. */
    @Test fun theModesAreInOrder() = everyCase { risk, run ->
        val today = ApprovalPolicy.decide(risk, run)
        if (today != Approval.Allow) assertEquals("Ask $run $risk", today, ApprovalPolicy.decide(risk, run, ApprovalMode.Ask))
        if (today == Approval.Allow) assertEquals("Autonomous $run $risk", today, ApprovalPolicy.decide(risk, run, ApprovalMode.Autonomous))
    }

    /** A preview does nothing Ask would ask about, and never waits for an answer. Tasks from elsewhere are asked about instead. */
    @Test fun aPreviewDoesNothingThatAskWouldAskAbout() = everyCase { risk, run ->
        val asked = ApprovalPolicy.decide(risk, run, ApprovalMode.Ask)
        val decided = ApprovalPolicy.decide(risk, run, ApprovalMode.Preview)
        val here = run.ownerTask && (ApprovalPolicy.byUser(run) || run.origin == RunOrigin.Child)
        assertEquals("$run $risk", if (here && asked != Approval.Allow) Approval.Preview else asked, decided)
    }

    private fun everyCase(check: (Risk, RunProvenance) -> Unit) {
        for (origin in RunOrigin.entries) for (attendance in Attendance.entries) for (group in FLAGS) for (parent in FLAGS) for (level in ActionRisk.entries)
            for (payment in FLAGS) for (asked in FLAGS) check(Risk(level, payment, ask.takeIf { asked }), RunProvenance(origin, attendance, group, parent))
    }

    private companion object {
        val FLAGS = listOf(false, true)
        const val WIDTH = 40
    }
}
