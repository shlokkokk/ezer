package com.shlok.ezer.task

import com.shlok.ezer.task.R
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.i18n.tr

internal fun seatWaitCopy(title: String?): String =
    if (title.isNullOrBlank()) tr(R.string.task_waiting_seat_other) else tr(R.string.task_waiting_seat, title)

internal fun TaskState.jumpTarget(own: String): String = (this as? TaskState.Held)?.reason?.ref ?: own
