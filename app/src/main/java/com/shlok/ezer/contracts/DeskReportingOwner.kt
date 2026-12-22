package com.shlok.ezer.contracts

import android.content.Context
import com.shlok.ezer.core.agent.TaskState

/** Reports whether the front-desk call owns ending notifications for a run. */
interface DeskReportingOwner {
    val deskReportsEnding: (runKey: String, end: TaskState) -> Boolean

    companion object {
        fun of(context: Context): DeskReportingOwner =
            context.applicationContext as? DeskReportingOwner
                ?: error("Application (${context.applicationContext.javaClass.name}) must implement DeskReportingOwner")
    }
}
