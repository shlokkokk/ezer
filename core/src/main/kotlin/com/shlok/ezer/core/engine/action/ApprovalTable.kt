package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Approval
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.Risk
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance

/** What is known about a step before anybody is asked. */
data class Stakes(
    val risk: Risk,
    /** Something that matters could not be found out: the app, the screen, or whether the same step already went out. */
    val unsure: Boolean = false,
    /** It would change something that is still there after the task. Only a preview looks at this. */
    val stays: Boolean = false,
)

/** Whether a step may be done, has to be asked about, is only noted, or is refused. The only place where this is decided. */
object ApprovalTable {
    /** The first line that fits counts. The order is the contract. */
    fun decide(stakes: Stakes, run: RunProvenance, mode: ApprovalMode): Approval {
        val risk = stakes.risk
        val now = modeFor(mode, run)
        return when {
            now == ApprovalMode.Preview -> if (risk.payment || stakes.stays || stakes.unsure || asks(ApprovalMode.Ask, risk)) Approval.Preview else Approval.Allow
            risk.payment -> if (ownerAtPhone(run)) Approval.Ask else Approval.Deny
            !run.ownerTask -> if (risk.ask != null || risk.level == ActionRisk.Irreversible || stakes.unsure) Approval.Deny else Approval.Allow
            !stakes.unsure && !asks(now, risk) -> Approval.Allow
            run.origin == RunOrigin.Ui && run.attendance == Attendance.Unattended -> Approval.Deny
            else -> Approval.Ask
        }
    }

    /** Payments and what could not be found out are asked about before this is looked at. */
    private fun asks(mode: ApprovalMode, risk: Risk): Boolean = when (mode) {
        ApprovalMode.Preview, ApprovalMode.Ask -> risk.ask != null || risk.level.outward && !risk.quiet
        ApprovalMode.Balanced -> risk.ask != null
        ApprovalMode.Autonomous -> risk.ask != null && !risk.level.outward
    }

    /** What a saved mode means for this run. Nobody but the owner on the phone gets a preview or the freest mode. */
    fun modeFor(mode: ApprovalMode, run: RunProvenance): ApprovalMode = when (mode) {
        ApprovalMode.Preview -> if (ownerAtPhone(run) || run.origin == RunOrigin.Child && run.ownerTask) mode else ApprovalMode.Ask
        ApprovalMode.Autonomous -> if (ownerAtPhone(run)) mode else ApprovalMode.Balanced
        else -> mode
    }

    private fun ownerAtPhone(run: RunProvenance) = run.ownerTask && run.origin == RunOrigin.Ui && run.attendance != Attendance.Unattended

    /**
     * The level a tool gives itself, together with its words for the owner. Such words mean that the tool does something that counts,
     * so it is never judged lower than something that reaches out. They are no reason to refuse it to a computer the owner connected.
     */
    fun declared(own: Risk?, hasWords: Boolean): Risk? = when {
        !hasWords -> own
        own == null -> Risk(ActionRisk.External)
        own.level.outward -> own
        else -> own.copy(level = ActionRisk.External)
    }
}
