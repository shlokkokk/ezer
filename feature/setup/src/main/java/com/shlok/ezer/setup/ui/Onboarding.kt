package com.shlok.ezer.setup.ui

import android.content.Context

class OnboardingState(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun modelSetupDone(): Boolean = prefs.getBoolean(MODEL_DONE, false)

    fun markModelSetupDone() {
        prefs.edit().putBoolean(MODEL_DONE, true).apply()
    }

    fun welcomeSeen(): Boolean = prefs.getBoolean(WELCOME_SEEN, false)

    fun markWelcomeSeen() {
        prefs.edit().putBoolean(WELCOME_SEEN, true).apply()
    }

    private companion object {
        const val PREFS = "onboarding"
        const val WELCOME_SEEN = "welcome_seen"
        const val MODEL_DONE = "model_setup_done"
    }
}
