package com.shlok.ezer.core.action

import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance

enum class ActionRisk { Read, Change, External, Irreversible, Unknown;

    
    val outward: Boolean get() = this == External || this == Irreversible || this == Unknown
}

/** [quiet]: it goes to the outside only to open, look up or do what the owner already agreed to, so [ApprovalMode.Ask] does not ask either. */
data class Risk(val level: ActionRisk, val payment: Boolean = false, val ask: ConfirmationRequest? = null, val quiet: Boolean = false) {
    
    val taskWide: Boolean get() = ask != null && !payment
}

enum class ConfirmChoice { Once, Task, Deny;

    val approved: Boolean get() = this != Deny
}

fun interface ApprovalSettings {
    
    fun mode(): ApprovalMode

    /** The user wants to see every message before it goes out. */
    val asksFirst: Boolean get() = mode() == ApprovalMode.Ask

    /** The whole task is a preview. One that became a preview on the way has done real things before. */
    val previews: Boolean get() = mode() == ApprovalMode.Preview

    companion object {
        
        val BALANCED = ApprovalSettings { ApprovalMode.Balanced }
    }
}

sealed interface Approval {
    
    data object Allow : Approval
    
    data object Ask : Approval

    /** Not done, and noted as what would have been done. */
    data object Preview : Approval
    
    data object Deny : Approval
}

/**
 * How often Ezer asks before it acts. It only ever concerns the tasks of the owner, and never what is paid.
 * In order from the one that asks most to the one that asks least: [TaskApproval] compares them.
 */
enum class ApprovalMode {
    /** Does nothing that leaves the phone or stays on it, and says what it would have done. Only for tasks the owner started on the phone. */
    Preview,

    /** Asks before anything leaves the phone, is deleted or cannot be undone. */
    Ask,

    /** Asks before calls, uninstalling and clearing data. */
    Balanced,

    /** Asks before paying and does the rest, in tasks the owner started on the phone. All other tasks stay as in [Balanced]. */
    Autonomous;

    companion object {
        /** Nothing saved is the usual way. Something nobody can read means asking, never doing more than was chosen. */
        fun saved(name: String?): ApprovalMode = if (name == null) Balanced else entries.firstOrNull { it.name == name } ?: Ask
    }
}

/** The mode of one task. What [now] says when it becomes stricter counts at once, and never more freedom than there was at the start. */
class TaskApproval(private val now: () -> ApprovalMode) : ApprovalSettings {
    private val start = now()
    override fun mode(): ApprovalMode = minOf(start, now())
    override val previews: Boolean get() = start == ApprovalMode.Preview
}

object ApprovalPolicy {
    /** Started by the owner on the phone, who is there. */
    fun byUser(run: RunProvenance): Boolean = run.origin == RunOrigin.Ui && run.attendance != Attendance.Unattended

    /**
     * What [mode] means for [run]. A plan or a message from another app is never only a preview: the owner would wait for something that
     * was never going to happen. It asks first instead, as the nearest careful way. A helper task previews when its task does: see [inherited].
     */
    fun modeOf(mode: ApprovalMode, run: RunProvenance): ApprovalMode =
        if (mode == ApprovalMode.Preview && !(run.ownerTask && (byUser(run) || run.origin == RunOrigin.Child))) ApprovalMode.Ask else mode

    /** A helper task is never freer than the task that started it, also when that changes on the way. */
    fun inherited(parent: ApprovalSettings, run: RunProvenance): ApprovalSettings = ApprovalSettings { modeOf(parent.mode(), run) }

    /** What a call says about itself. [askFirst] are its words for [ApprovalMode.Ask]: a call that has some is asked about there, however mild it calls itself. */
    fun declared(own: Risk?, askFirst: ConfirmationRequest?): Risk? =
        if (askFirst != null && own?.level?.outward != true) (own ?: Risk(ActionRisk.Irreversible)).copy(level = ActionRisk.Irreversible) else own

    fun decide(risk: Risk, run: RunProvenance = RunProvenance(), mode: ApprovalMode = ApprovalMode.Balanced): Approval {
        val byUser = byUser(run)
        if (modeOf(mode, run) == ApprovalMode.Preview) return if (risk.payment || asks(risk, byUser, ApprovalMode.Ask)) Approval.Preview else Approval.Allow
        return when {
            risk.payment -> if (byUser) Approval.Ask else Approval.Deny
            !run.ownerTask -> if (risk.ask != null || risk.level == ActionRisk.Irreversible) Approval.Deny else Approval.Allow
            !asks(risk, byUser, mode) -> Approval.Allow
            run.origin == RunOrigin.Ui && !byUser -> Approval.Deny
            else -> Approval.Ask
        }
    }

    private fun asks(risk: Risk, byUser: Boolean, mode: ApprovalMode): Boolean = when (mode) {
        ApprovalMode.Preview, ApprovalMode.Ask -> risk.ask != null || risk.level.outward && !risk.quiet
        ApprovalMode.Balanced -> risk.ask != null
        // A question about something harmless exists only because the owner switched it on, such as asking before a picture is saved.
        ApprovalMode.Autonomous -> risk.ask != null && !(byUser && risk.level.outward)
    }
}
