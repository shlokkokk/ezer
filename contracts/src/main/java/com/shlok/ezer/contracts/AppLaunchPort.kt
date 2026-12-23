package com.shlok.ezer.contracts

import android.content.Intent

interface AppLaunchPort {
    val isForeground: Boolean
    fun openConversationIntent(threadId: String?): Intent

    interface Owner {
        val appLaunchPort: AppLaunchPort
    }
}
