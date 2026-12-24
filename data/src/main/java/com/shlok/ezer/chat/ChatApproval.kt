package com.shlok.ezer.chat

import android.content.Context
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.settings.ApprovalPrefs

/** How often Ezer asks in the tasks of this chat, as it is set now. */
fun approvalMode(context: Context, conversationId: String): ApprovalMode =
    ApprovalPrefs.get(context).mode(ConversationStore.shared(context).runApproval(conversationId))
