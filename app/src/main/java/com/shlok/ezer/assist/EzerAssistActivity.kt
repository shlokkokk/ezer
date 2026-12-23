package com.shlok.ezer.assist

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.shlok.ezer.platform.AppLaunch

class EzerAssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!EzerVoiceInteractionService.showSession()) {
            startActivity(AppLaunch.mainPage(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }
}
