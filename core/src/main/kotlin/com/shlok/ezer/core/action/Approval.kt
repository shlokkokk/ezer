package com.shlok.ezer.core.action

import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance

enum class ActionRisk { Read, Change, External, Irreversible, Unknown;

    
    val outward: Boolean get() = this == External || this == Irreversible || this == Unknown
}

data class Risk(val level: ActionRisk, val payment: Boolean = false, val ask: ConfirmationRequest? = null) {
    
    val taskWide: Boolean get() = ask != null && !payment
}

enum class ConfirmChoice { Once, Task, Deny;

    val approved: Boolean get() = this != Deny
}

fun interface ApprovalSettings {
    
    fun autonomous(): Boolean

    fun mode(): ApprovalMode = ApprovalMode.Balanced

    companion object {
        
        val ASK = ApprovalSettings { false }
    }
}

sealed interface Approval {
    
    data object Allow : Approval
    
    data object Ask : Approval
    
    data object Deny : Approval
}

/** How often Ezer asks before it acts. It only ever concerns the tasks of the owner, and never what is paid. */
enum class ApprovalMode {
    /** Asks before anything leaves the phone, is deleted or cannot be undone. */
    Ask,

    /** Asks before calls, uninstalling and clearing data. */
    Balanced,

    /** Asks before paying and does the rest, in tasks the owner started on the phone. All other tasks stay as in [Balanced]. */
    Autonomous,
}

object ApprovalPolicy {
    fun decide(risk: Risk, run: RunProvenance = RunProvenance(), mode: ApprovalMode = ApprovalMode.Balanced): Approval {
        val byUser = run.origin == RunOrigin.Ui && run.attendance != Attendance.Unattended
        return when {
            risk.payment -> if (byUser) Approval.Ask else Approval.Deny
            !run.ownerTask -> if (risk.ask != null || risk.level == ActionRisk.Irreversible) Approval.Deny else Approval.Allow
            !asks(risk, byUser, mode) -> Approval.Allow
            run.origin == RunOrigin.Ui && !byUser -> Approval.Deny
            else -> Approval.Ask
        }
    }

    private fun asks(risk: Risk, byUser: Boolean, mode: ApprovalMode): Boolean = when (mode) {
        ApprovalMode.Ask -> risk.ask != null || risk.level.outward
        ApprovalMode.Balanced -> risk.ask != null
        // A question about something harmless exists only because the owner switched it on, such as asking before a picture is saved.
        ApprovalMode.Autonomous -> risk.ask != null && !(byUser && risk.level.outward)
    }
}
