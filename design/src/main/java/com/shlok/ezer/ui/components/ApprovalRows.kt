package com.shlok.ezer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.i18n.ApprovalCopy
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform

/** The three ways to ask, each with an example. Choosing the one that asks least is confirmed once more. */
@Composable
fun ApprovalRows(selected: ApprovalMode?, onPick: (ApprovalMode) -> Unit, first: Boolean = true) {
    val ask = rememberAsk()
    val owner = LocalOwnerCheck.current
    ApprovalMode.entries.forEachIndexed { i, mode ->
        RadioRow(
            ApprovalCopy.name(mode), selected == mode,
            onClick = {
                when (mode) {
                    selected -> Unit
                    ApprovalMode.Autonomous -> ask(Question(S.platform.approvalAutonomousQuestion, S.platform.approvalAutonomousBody,
                        S.platform.approvalAutonomousYes, tag = "approval-yes")) {
                        owner.ask(S.platform.approvalAutonomousQuestion, always = true) { onPick(mode) }
                    }
                    else -> onPick(mode)
                }
            },
            subtitle = ApprovalCopy.about(mode), first = first && i == 0, modifier = Modifier.testTag("approval-${mode.name}"),
        )
    }
}
