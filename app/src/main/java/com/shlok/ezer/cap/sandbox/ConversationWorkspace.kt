package com.shlok.ezer.cap.sandbox

import android.content.Context
import com.shlok.ezer.contracts.WorkspaceLookup
import com.shlok.ezer.contracts.WorkspaceKey

/** The workspace of a conversation: its project's when it belongs to one, otherwise its own. */
fun workspaceKeyOf(context: Context, conversationId: String): WorkspaceKey =
    (context.applicationContext as? WorkspaceLookup.Owner)?.workspaceLookup?.projectIdOf(conversationId)
        ?.let(WorkspaceKey::Project)
        ?: WorkspaceKey.Conversation(conversationId)
