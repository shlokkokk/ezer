package com.shlok.ezer.i18n

import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform

/** The names of the three ways to ask, the same in the settings, in a chat and on the capsule. */
object ApprovalCopy {
    fun name(mode: ApprovalMode): String = when (mode) {
        ApprovalMode.Preview -> S.platform.approvalPreview
        ApprovalMode.Ask -> S.platform.approvalAsk
        ApprovalMode.Balanced -> S.platform.approvalBalanced
        ApprovalMode.Autonomous -> S.platform.approvalAutonomous
    }

    fun about(mode: ApprovalMode): String = when (mode) {
        ApprovalMode.Preview -> S.platform.approvalPreviewAbout
        ApprovalMode.Ask -> S.platform.approvalAskAbout
        ApprovalMode.Balanced -> S.platform.approvalBalancedAbout
        ApprovalMode.Autonomous -> S.platform.approvalAutonomousAbout
    }
}
