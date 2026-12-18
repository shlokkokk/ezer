package com.shlok.ezer.about

import android.content.Context

class StarPromptState(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun starred(): Boolean = prefs.getBoolean(STARRED, false)

    fun markStarred() { prefs.edit().putBoolean(STARRED, true).apply() }

    
    fun lastVersion(): Int = prefs.getInt(LAST_VERSION, 0)

    fun markShown(version: Int) { prefs.edit().putInt(LAST_VERSION, version).apply() }

    private companion object {
        const val PREFS = "star_prompt"
        const val STARRED = "starred"
        const val LAST_VERSION = "last_version"
    }
}

object StarPromptPolicy {
    fun shouldShow(starred: Boolean, lastVersion: Int, currentVersion: Int, existingUser: Boolean): Boolean {
        if (starred) return false
        if (lastVersion == 0) return existingUser
        return currentVersion > lastVersion
    }
}
