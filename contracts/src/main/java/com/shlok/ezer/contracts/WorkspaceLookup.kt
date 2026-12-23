package com.shlok.ezer.contracts

import android.content.Context

/**
 * Narrow lookup contract that maps a conversation ID to its project or workspace wire key.
 */
interface WorkspaceLookup {
    fun projectIdOf(conversationId: String): String?
    fun workspaceWireOf(conversationId: String): String
    fun isShared(conversationId: String): Boolean

    interface Owner {
        val workspaceLookup: WorkspaceLookup
    }

    companion object {
        fun of(context: Context): WorkspaceLookup =
            (context.applicationContext as? Owner)?.workspaceLookup
                ?: error("Application (${context.applicationContext.javaClass.name}) must implement WorkspaceLookup.Owner")
    }
}
