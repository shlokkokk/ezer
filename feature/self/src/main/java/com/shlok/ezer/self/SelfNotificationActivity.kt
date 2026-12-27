package com.shlok.ezer.self

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.shlok.ezer.contracts.AppLaunchPort
import com.shlok.ezer.core.engine.self.SelfScreen

/** Receives the app's immutable notification PendingIntent. */
class SelfNotificationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val screen = intent.getStringExtra(SelfIntents.EXTRA_SCREEN)?.let(SelfScreen::of)
            val file = intent.getStringExtra(SelfIntents.EXTRA_FILE)?.let { path ->
                SelfFileRequest(
                    intent.getStringExtra(SelfIntents.EXTRA_FILE_CONVERSATION).orEmpty(),
                    path,
                    intent.getStringExtra(SelfIntents.EXTRA_FILE_NAME),
                )
            }
            val url = intent.getStringExtra(SelfIntents.EXTRA_URL)
            val loginHost = intent.getStringExtra(SelfIntents.EXTRA_LOGIN_HOST)
            if (screen != null || file != null || url != null || loginHost != null) {
                SelfUi.of(application).requestOpen(
                    screen = screen,
                    file = file,
                    url = url,
                    loginHost = loginHost,
                    newTab = intent.getBooleanExtra(SelfIntents.EXTRA_NEW_TAB, false),
                    show = intent.getBooleanExtra(SelfIntents.EXTRA_SHOW, true),
                )
            }
        }
        startActivity((applicationContext as AppLaunchPort.Owner).appLaunchPort.openConversationIntent(null))
        finish()
    }
}
