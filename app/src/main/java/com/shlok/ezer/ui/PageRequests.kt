package com.shlok.ezer.ui

import android.content.Context
import android.content.Intent
import com.shlok.ezer.chat.ui.ChatViewModel
import com.shlok.ezer.contracts.AppIntentExtras
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat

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

/**
 * All an intent can ask of the main page. The page is exported, so any app can send one: nothing here starts a task, a
 * recording or a call, changes a setting, or reaches secrets, root or developer pages. Text only lands in an input box.
 * The voice call is not here, it needs the one-time pass of Ezer's own buttons (`OwnVoiceCallTap`).
 */
internal data class MainRequest(
    /** Not checked yet. [openRequestedOrTell] opens it only if there is such a chat. */
    val conversation: String? = null,
    val calls: Boolean = false,
    val callHistoryId: String? = null,
    val callStandby: Boolean = false,
    val teach: Boolean = false,
    val teachGoal: String? = null,
    val capsuleSettings: Boolean = false,
    val draftText: String? = null,
    /** An empty chat with the keyboard open. */
    val newChat: Boolean = false,
    /** The page that installs an update. */
    val update: Boolean = false,
) {
    companion object {
        fun read(text: (String) -> String?, flag: (String) -> Boolean): MainRequest {
            fun words(key: String) = text(key)?.takeIf { it.isNotBlank() }
            val calls = flag(AppIntentExtras.EXTRA_OPEN_CALLS)
            val teach = flag(AppIntentExtras.EXTRA_OPEN_TEACH)
            return MainRequest(
                conversation = words(AppIntentExtras.EXTRA_OPEN_CONVERSATION),
                calls = calls,
                callHistoryId = if (calls) words(AppIntentExtras.EXTRA_CALL_HISTORY_ID) else null,
                callStandby = flag(AppIntentExtras.EXTRA_OPEN_CALL_STANDBY),
                teach = teach,
                teachGoal = if (teach) words(AppIntentExtras.EXTRA_TEACH_GOAL) else null,
                capsuleSettings = flag(AppIntentExtras.EXTRA_OPEN_CAPSULE_SETTINGS),
                draftText = words(AppIntentExtras.EXTRA_DRAFT_TEXT),
                newChat = flag(AppIntentExtras.EXTRA_NEW_CHAT),
                update = flag(AppIntentExtras.EXTRA_OPEN_UPDATE),
            )
        }

        /** Another app can put extras into an intent that cannot be read at all. That is no request, not a crash. */
        fun of(intent: Intent): MainRequest = try {
            read(intent::getStringExtra) { intent.getBooleanExtra(it, false) }
        } catch (e: RuntimeException) {
            EzerLog.w("EzerMain", "ignored an intent with unreadable extras", e)
            MainRequest()
        }
    }
}

/** A notification can be older than the chat it belongs to. Without a word the user would see an unrelated chat. */
internal fun ChatViewModel.openRequestedOrTell(context: Context, conversationId: String) {
    if (!openRequested(conversationId)) context.showNotice(S.chat.notFound, long = true)
}
