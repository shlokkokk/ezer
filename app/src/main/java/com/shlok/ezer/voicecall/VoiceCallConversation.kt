package com.shlok.ezer.voicecall

object VoiceCallConversation {
    
    fun pick(showing: String?, parentOf: (String) -> String?, claim: () -> String): String =
        showing?.let { parentOf(it) ?: it } ?: claim()
}
