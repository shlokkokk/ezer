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

    companion object {
        
        val ASK = ApprovalSettings { false }
    }
}

sealed interface Approval {
    
    data object Allow : Approval
    
    data object Ask : Approval
    
    data object Deny : Approval
}

object ApprovalPolicy {
    fun decide(risk: Risk, run: RunProvenance = RunProvenance()): Approval = when {
        risk.payment -> if (run.origin == RunOrigin.Ui && run.attendance != Attendance.Unattended) Approval.Ask else Approval.Deny
        !run.ownerTask -> if (risk.ask != null || risk.level == ActionRisk.Irreversible) Approval.Deny else Approval.Allow
        risk.ask == null -> Approval.Allow
        run.origin == RunOrigin.Ui && run.attendance == Attendance.Unattended -> Approval.Deny
        else -> Approval.Ask
    }
}
