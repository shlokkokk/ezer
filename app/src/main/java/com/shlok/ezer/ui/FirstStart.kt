package com.shlok.ezer.ui

import android.content.Context
import androidx.core.content.edit

/** Whether the app has been opened before, so its long start is shown once. */
internal object FirstStart {
    fun take(context: Context): Boolean {
        val prefs = context.getSharedPreferences("start", Context.MODE_PRIVATE)
        if (prefs.getBoolean("seen", false)) return false
        prefs.edit { putBoolean("seen", true) }
        return true
    }
}
