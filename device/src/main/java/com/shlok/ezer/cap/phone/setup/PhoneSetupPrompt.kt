package com.shlok.ezer.cap.phone.setup

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class PhoneSetupPrompt(context: Context) {
    
    data class Need(val conversationId: String?, val runId: String?)

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _needed = MutableStateFlow<Need?>(null)
    val needed: StateFlow<Need?> = _needed.asStateFlow()

    fun request(conversationId: String?, runId: String?) {
        _needed.value = Need(conversationId, runId)
    }

    fun clear() {
        _needed.value = null
    }

    
    fun guideSeen(): Boolean = prefs.getBoolean(SEEN, false)

    fun markGuideSeen() {
        prefs.edit().putBoolean(SEEN, true).apply()
    }

    private companion object {
        const val PREFS = "phone_setup"
        const val SEEN = "guide_seen"
    }
}
