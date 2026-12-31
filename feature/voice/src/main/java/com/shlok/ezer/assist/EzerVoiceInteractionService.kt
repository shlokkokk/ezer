package com.shlok.ezer.assist

import android.content.Context
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import com.shlok.ezer.assistant.AssistantSession
import com.shlok.ezer.assistant.LockedWords
import com.shlok.ezer.diag.EzerLog

class EzerVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        active = this
        (applicationContext as? Owner)?.assistantReady(this)
    }

    override fun onShutdown() {
        if (active === this) active = null
        super.onShutdown()
    }

    /** What waits for the assistant: only from here on may the phone's microphone be used in the background. */
    interface Owner { fun assistantReady(context: Context) }

    companion object {
        private const val TAG = "Assistant"
        @Volatile private var active: EzerVoiceInteractionService? = null

        
        fun showSession(): Boolean = show(Bundle())

        /** The user said the phrase: the panel opens and listens at once. */
        fun wake(): Boolean = show(Bundle().apply { putBoolean(AssistantSession.EXTRA_LISTEN, true) })

        /** What was said while the phone was locked, now that it is open. */
        fun goOn(words: String): Boolean = show(Bundle().apply { putString(AssistantSession.EXTRA_WORDS, words) })

        private fun show(args: Bundle): Boolean {
            val service = active ?: return false.also { EzerLog.w(TAG, "the system has not connected the assistant") }
            return runCatching {
                // There is nothing to see on a lock screen, and what is on it is not for Ezer.
                val screen = if (LockedWords.locked(service)) 0 else VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT
                service.showSession(args, screen)
            }.onFailure { EzerLog.w(TAG, "the panel did not open", it) }.isSuccess
        }
    }
}
