package com.shlok.ezer.cap.sandbox

import android.content.Context
import com.shlok.ezer.core.engine.workspace.TreeLock

interface SandboxOwner {
    val sandboxState: SandboxState
    val sandboxTree: TreeLock

    companion object {
        fun of(context: Context): SandboxOwner = context.applicationContext as? SandboxOwner
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement SandboxOwner to give the sandbox's shared state")
    }
}
