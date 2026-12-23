package com.shlok.ezer.i18n

import com.shlok.ezer.platform.R
import com.shlok.ezer.core.frontdesk.ActionKind
import com.shlok.ezer.core.frontdesk.DeskEvent

fun deskEventLine(event: DeskEvent): String = when (event) {
    is DeskEvent.Started -> tr(R.string.desk_report_started)
    is DeskEvent.Queued -> trPlural(R.plurals.queue_ahead, event.position)
    is DeskEvent.Progress -> event.line
    is DeskEvent.NeedsAnswer -> tr(R.string.desk_report_needs_answer, event.prompt)
    is DeskEvent.NeedsAction -> tr(when (event.kind) {
        ActionKind.Confirm -> R.string.desk_report_needs_confirm
        ActionKind.Takeover -> R.string.desk_report_needs_takeover
        ActionKind.Prerequisite -> R.string.desk_report_needs_prerequisite
    })
    is DeskEvent.Succeeded -> tr(R.string.desk_report_succeeded, event.answer)
    is DeskEvent.Failed -> tr(R.string.desk_report_failed, event.reason)
    is DeskEvent.Cancelled -> tr(R.string.desk_report_cancelled)
}
