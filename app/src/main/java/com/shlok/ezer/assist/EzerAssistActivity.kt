package com.shlok.ezer.assist

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.shlok.ezer.ui.MainActivity

class EzerAssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!EzerVoiceInteractionService.showSession()) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }
}
