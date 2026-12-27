package com.shlok.ezer.i18n

import com.shlok.ezer.core.engine.frontdesk.ActionKind
import com.shlok.ezer.core.engine.frontdesk.DeskEvent
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform

fun deskEventLine(event: DeskEvent): String = when (event) {
    is DeskEvent.Started -> S.platform.deskReportStarted
    is DeskEvent.Queued -> S.platform.queueAhead(position = event.position)
    is DeskEvent.Progress -> event.line
    is DeskEvent.NeedsAnswer -> S.platform.deskReportNeedsAnswer(prompt = event.prompt)
    is DeskEvent.NeedsAction -> (when (event.kind) {
        ActionKind.Confirm -> S.platform.deskReportNeedsConfirm
        ActionKind.Takeover -> S.platform.deskReportNeedsTakeover
        ActionKind.Prerequisite -> S.platform.deskReportNeedsPrerequisite
    })
    is DeskEvent.Succeeded -> S.platform.deskReportSucceeded(answer = event.answer)
    is DeskEvent.Failed -> S.platform.deskReportFailed(reason = event.reason)
    is DeskEvent.Cancelled -> S.platform.deskReportCancelled
}
