package com.shlok.ezer.task

import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

internal fun seatWaitCopy(title: String?): String =
    if (title.isNullOrBlank()) S.taskEngine.waitingSeatOther else S.taskEngine.waitingSeat(title = title)

fun TaskState.jumpTarget(own: String): String = (this as? TaskState.Held)?.reason?.ref ?: own
