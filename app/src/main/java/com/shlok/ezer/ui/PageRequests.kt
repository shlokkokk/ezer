package com.shlok.ezer.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.shlok.ezer.chat.ui.ChatViewModel
import com.shlok.ezer.feature.chat.R as ChatR

/**
 * Whether the main page still has to act on its intent when it is created.
 *
 * Android hands the same intent over again when it rebuilds the page and when the user returns from Recents after the
 * app was closed. Acting on it again would pull the user out of their chat because of a notification from hours ago.
 */
internal object PageRequests {
    /** Open a chat, a page or the voice call. These are done as soon as the page is up, so a rebuilt page skips them. */
    fun openPages(restored: Boolean, intentFlags: Int): Boolean = !restored && !fromRecents(intentFlags)

    /**
     * Shared text and files. Reading files takes time, so a rebuilt page goes on with a share that was not finished.
     * A new page from Recents skips it: the share is old, and the right to read its files is gone.
     */
    fun takeShare(restored: Boolean, shareHandled: Boolean, isShare: Boolean, intentFlags: Int): Boolean =
        !shareHandled && if (restored) isShare else !fromRecents(intentFlags)

    private fun fromRecents(intentFlags: Int): Boolean = intentFlags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
}

/** A notification can be older than the chat it belongs to. Without a word the user would see an unrelated chat. */
internal fun ChatViewModel.openRequestedOrTell(context: Context, conversationId: String) {
    if (!openRequested(conversationId)) Toast.makeText(context, ChatR.string.chat_not_found, Toast.LENGTH_LONG).show()
}
