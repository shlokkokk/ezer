package com.shlok.ezer.home

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.shlok.ezer.contracts.AppIntentExtras
import com.shlok.ezer.contracts.OwnVoiceCallTap
import com.shlok.ezer.ui.MainActivity

/**
 * The voice button of the widget and of the app icon. It shows nothing and passes the tap on. A voice call turns on the
 * microphone, so the main page wants a pass that works once, and a button that stays on the home screen for weeks cannot
 * carry one. Other apps cannot open this page.
 */
class HomeVoiceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(AppIntentExtras.EXTRA_OPEN_VOICE_CALL, true)
                .putExtra(AppIntentExtras.EXTRA_VOICE_CALL_PASS, OwnVoiceCallTap.newPass()),
        )
        finish()
    }

    companion object {
        fun intent(context: Context): Intent = Intent(Intent.ACTION_VIEW).setClass(context, HomeVoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
