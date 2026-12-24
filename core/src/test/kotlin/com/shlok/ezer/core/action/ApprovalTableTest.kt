package com.shlok.ezer.core.action

import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import java.io.File
import org.junit.Assert.assertEquals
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
                    when (decide(it, run)) { Approval.Allow -> "+"; Approval.Ask -> "?"; Approval.Deny -> "x" }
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

    private companion object {
        val FLAGS = listOf(false, true)
        const val WIDTH = 40
    }
}
