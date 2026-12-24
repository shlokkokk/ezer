package com.shlok.ezer.contracts

import com.shlok.ezer.core.workspace.SandboxError

/** Access level for a user-granted SAF folder root. */
enum class FolderWriteAccess {
    ProviderReadOnly, ReadOnly, ReadWrite;

    val writable get() = this == ReadWrite

    fun requireWritable() {
        if (!writable) throw SandboxError("folder_access_denied", "This folder is read-only. Work on a workspace copy.", true)
    }
}

/** Narrow store contract so `cap.sandbox` does not depend on `settings`. */
interface GrantedFolderStore {
    fun writeAccess(path: String, writeGranted: Boolean, supportsCreate: Boolean): FolderWriteAccess
    fun setWriteEnabled(root: String, enabled: Boolean)
    fun forgetFolder(root: String)
}
