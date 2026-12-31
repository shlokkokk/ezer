package com.shlok.ezer.core.action

import com.shlok.ezer.core.engine.action.ApprovalPolicy
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import org.junit.Assert.assertEquals
import org.junit.Test

class ApprovalPolicyTest {
    private val ask = ConfirmationRequest(IrrevAction.other, "10086", "Call 10086", null, "calls")

    @Test fun onlyPaymentAndDeclaredAsksAsk() {
        for (level in ActionRisk.entries) {
            assertEquals("$level", Approval.Allow, ApprovalPolicy.decide(Risk(level)))
            assertEquals("$level payment", Approval.Ask, ApprovalPolicy.decide(Risk(level, payment = true)))
            assertEquals("$level ask", Approval.Ask, ApprovalPolicy.decide(Risk(level, ask = ask)))
        }
    }

    @Test fun everyOriginAndAttendance() {
        for (origin in RunOrigin.entries) for (attendance in Attendance.entries) for (group in listOf(false, true)) for (level in ActionRisk.entries) {
            val run = RunProvenance(origin, attendance, group)
            val owner = !group && origin in setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Trigger)
            val noMoney = if (level == ActionRisk.Irreversible && !owner) Approval.Deny else Approval.Allow
            assertEquals("$run $level", noMoney, ApprovalPolicy.decide(Risk(level), run))
            val pay = if (origin == RunOrigin.Ui && attendance != Attendance.Unattended) Approval.Ask else Approval.Deny
            assertEquals("$run $level payment", pay, ApprovalPolicy.decide(Risk(level, payment = true), run))
            val asks = if (owner && !(origin == RunOrigin.Ui && attendance == Attendance.Unattended)) Approval.Ask else Approval.Deny
            assertEquals("$run $level ask", asks, ApprovalPolicy.decide(Risk(level, ask = ask), run))
        }
    }
}
