package com.shlok.ezer.assist

import android.content.Context
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import com.shlok.ezer.assistant.AssistantSession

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
        @Volatile private var active: EzerVoiceInteractionService? = null

        
        fun showSession(): Boolean = show(Bundle())

        /** The user said the phrase: the panel opens and listens at once. */
        fun wake(): Boolean = show(Bundle().apply { putBoolean(AssistantSession.EXTRA_LISTEN, true) })

        private fun show(args: Bundle): Boolean {
            val service = active ?: return false
            return runCatching {
                service.showSession(args, VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
            }.isSuccess
        }
    }
}
