package com.shlok.ezer.takeover

import android.content.Context
import android.content.Intent

/**
 * Host contract implemented by the task layer so [TakeoverActivity] can forward
 * notification/system takeover intents without depending directly on `task`.
 */
interface TakeoverHost {
    fun handleAction(context: Context, intent: Intent)

    companion object {
        @Volatile
        var current: TakeoverHost? = null
    }
}
