package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Approval
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.ApprovalSettings
import com.shlok.ezer.core.action.Risk
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.safety.gate.ConfirmationRequest

/** Whether a step may be done, has to be asked about, is only noted, or is refused. The only place where this is decided. */
object ApprovalPolicy {
    /** The first line that fits counts. The order is the contract. */
    fun decide(risk: Risk, run: RunProvenance = RunProvenance(), mode: ApprovalMode = ApprovalMode.Balanced): Approval {
        val now = modeOf(mode, run)
        return when {
            now == ApprovalMode.Preview -> if (risk.payment || asks(ApprovalMode.Ask, risk)) Approval.Preview else Approval.Allow
            // Money is only ever spent with the owner's finger on the phone.
            risk.payment -> if (byUser(run)) Approval.Ask else Approval.Deny
            !run.ownerTask -> if (risk.ask != null || risk.level == ActionRisk.Irreversible) Approval.Deny else Approval.Allow
            !asks(now, risk) -> Approval.Allow
            // Started on the phone, and nobody is there to say yes. A message or a plan can ask through its chat.
            run.origin == RunOrigin.Ui && run.attendance == Attendance.Unattended -> Approval.Deny
            else -> Approval.Ask
        }
    }

    private fun asks(mode: ApprovalMode, risk: Risk): Boolean = when (mode) {
        ApprovalMode.Preview, ApprovalMode.Ask -> risk.ask != null || risk.level.outward && !risk.quiet
        ApprovalMode.Balanced -> risk.ask != null
        // A question about something harmless exists only because the owner switched it on, such as asking before a picture is saved.
        ApprovalMode.Autonomous -> risk.ask != null && !risk.level.outward
    }

    /**
     * What [mode] means for [run]. The freest mode is only for the owner on the phone. A plan or a message from another app is never only a preview,
     * because the owner would wait for something that was never going to happen: it asks first instead. A helper task previews when its task does.
     */
    fun modeOf(mode: ApprovalMode, run: RunProvenance): ApprovalMode = when (mode) {
        ApprovalMode.Preview -> if (ownerAtPhone(run) || run.ownerTask && run.origin == RunOrigin.Child) mode else ApprovalMode.Ask
        ApprovalMode.Autonomous -> if (ownerAtPhone(run)) mode else ApprovalMode.Balanced
        else -> mode
    }

    /** Started on the phone by somebody who is still there. */
    fun byUser(run: RunProvenance): Boolean = run.origin == RunOrigin.Ui && run.attendance != Attendance.Unattended

    private fun ownerAtPhone(run: RunProvenance) = run.ownerTask && byUser(run)

    /** The mode of a helper task. It follows its parent also when that changes on the way, and is never freer. */
    fun inherited(parent: ApprovalSettings, run: RunProvenance): ApprovalSettings = ApprovalSettings { modeOf(parent.mode(), run) }

    /** What a call says about itself. When it has [words] for the owner it does something that counts, however mild it calls itself. */
    fun declared(own: Risk?, words: ConfirmationRequest?): Risk? =
        if (words == null || own != null && own.level.outward) own else (own ?: Risk(ActionRisk.Irreversible)).copy(level = ActionRisk.Irreversible)
}

/**
 * The mode of one task: what the user makes stricter on the way counts at once, what they loosen counts from the next task on.
 * [ApprovalMode] stands from strict to free.
 */
class TaskApproval(private val now: () -> ApprovalMode) : ApprovalSettings {
    private val atStart = read()

    override fun mode(): ApprovalMode = minOf(atStart, read())

    /** A task that became a preview on the way did real things before, so it is not called one. */
    override val previews: Boolean get() = atStart == ApprovalMode.Preview

    /** Settings that cannot be read must not mean less asking. */
    private fun read(): ApprovalMode = try { now() } catch (e: Exception) { ApprovalMode.Ask }
}
