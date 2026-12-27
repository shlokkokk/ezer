package com.shlok.ezer.contracts

import android.content.Context
import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.RemoteUploads

/** The desk that answers chats started from a computer. */
interface ExternalDeskOwner {
    fun externalDesk(uploads: RemoteUploads?): ExternalDesk

    companion object {
        fun of(context: Context, uploads: RemoteUploads?): ExternalDesk =
            (context.applicationContext as? ExternalDeskOwner)?.externalDesk(uploads)
                ?: error("Application (${context.applicationContext.javaClass.name}) must implement ExternalDeskOwner")
    }
}
