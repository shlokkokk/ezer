package com.shlok.ezer.contracts

import android.content.Context
import com.shlok.ezer.core.engine.workspace.TreeLock
import com.shlok.ezer.core.engine.workspace.FileGate
import java.io.File

/** Where the files of each chat live, for stores that read and write them. */
interface WorkspaceFiles {
    val tree: TreeLock
    val gate: FileGate

    /** The folder of this chat. Chats in one project share a folder. */
    fun dirOf(conversationId: String): File

    interface Owner {
        val workspaceFiles: WorkspaceFiles
    }

    companion object {
        fun of(context: Context): WorkspaceFiles =
            (context.applicationContext as? Owner)?.workspaceFiles
                ?: error("the Application (${context.applicationContext.javaClass.name}) must implement WorkspaceFiles.Owner")
    }
}
