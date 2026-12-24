package com.shlok.ezer.assist

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession

class EzerVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        active = this
        com.shlok.ezer.wake.WakeService.sync(this)
    }

    override fun onShutdown() {
        if (active === this) active = null
        super.onShutdown()
    }

    companion object {
        @Volatile private var active: EzerVoiceInteractionService? = null

        
        fun showSession(): Boolean = show(Bundle())

        /** The user said the phrase: the panel opens and listens at once. */
        fun wake(): Boolean = show(Bundle().apply { putBoolean(EXTRA_LISTEN, true) })

        const val EXTRA_LISTEN = "com.shlok.ezer.assist.LISTEN"

        private fun show(args: Bundle): Boolean {
            val service = active ?: return false
            return runCatching {
                service.showSession(args, VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
            }.isSuccess
        }
    }
}
