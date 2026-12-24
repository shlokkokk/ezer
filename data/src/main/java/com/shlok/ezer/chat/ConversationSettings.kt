package com.shlok.ezer.chat

import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.settings.ModelChoice

data class ConversationSettings(
    val main: ModelChoice? = null,
    val effort: String? = null,
    /** Null follows the setting for everything. */
    val approval: ApprovalMode? = null,
    /** What [approval] was before the chat became a preview, to go back to. */
    val beforePreview: ApprovalMode? = null,
)
