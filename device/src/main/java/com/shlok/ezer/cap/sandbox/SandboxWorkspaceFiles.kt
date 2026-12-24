package com.shlok.ezer.cap.sandbox

import com.shlok.ezer.contracts.WorkspaceFiles
import com.shlok.ezer.contracts.WorkspaceKey
import com.shlok.ezer.core.workspace.SandboxTree
import com.shlok.ezer.core.workspace.WorkspaceFileGate
import java.io.File

class SandboxWorkspaceFiles(
    private val dirs: SandboxDirs,
    private val resolve: (String) -> WorkspaceKey = WorkspaceKey::Conversation,
) : WorkspaceFiles {
    override val tree: SandboxTree get() = dirs.tree
    override val gate: WorkspaceFileGate get() = dirs.gate
    override fun dirOf(conversationId: String): File = dirs.workspace(resolve(conversationId))
}
