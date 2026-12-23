package com.shlok.ezer.chat

import com.shlok.ezer.core.workspace.WorkspaceFileGate
import java.io.File

/** Opens the few inner parts of the chat stores that tests in other modules check. */
object ChatStoreForTest {
    fun usage(store: ConversationStore, id: String) = store.usageSnapshot(id)

    fun hidesRawReason(reason: String): Boolean = StepRow.shouldHideRawReason(reason)

    fun checkRetryAttachments(workspace: File, paths: List<String>, gate: WorkspaceFileGate) =
        com.shlok.ezer.chat.checkRetryAttachments(workspace, paths, gate)

    fun copyRetryAttachments(source: File, target: File, paths: List<String>, maxBytes: Long, gate: WorkspaceFileGate) =
        com.shlok.ezer.chat.copyRetryAttachments(source, target, paths, maxBytes, gate)

    fun copyInboxTree(source: File, target: File, maxBytes: Long) = com.shlok.ezer.chat.copyInboxTree(source, target, maxBytes)

    fun copyGeneratedAudioTree(source: File, target: File, maxBytes: Long) =
        com.shlok.ezer.chat.copyGeneratedAudioTree(source, target, maxBytes)
}
