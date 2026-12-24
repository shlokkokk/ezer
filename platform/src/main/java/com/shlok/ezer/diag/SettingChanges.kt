package com.shlok.ezer.diag

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/** Test builds only: writes down which setting changes and when. Of a text only that it changed, since it can be private. */
object SettingChanges {
    private const val TAG = "EzerSetting"

    /** Android itself holds listeners only weakly. */
    private val listeners = mutableListOf<Pair<SharedPreferences, SharedPreferences.OnSharedPreferenceChangeListener>>()

    fun watch(context: Context) {
        if (!EzerLog.detailed) return
        val names = File(context.dataDir, "shared_prefs").list().orEmpty().filter { it.endsWith(".xml") }.map { it.removeSuffix(".xml") }
        synchronized(listeners) {
            if (listeners.isNotEmpty()) return
            for (name in names) {
                val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { all, key -> EzerLog.d(TAG) { "$name/$key ${value(key, runCatching { all.all[key] }.getOrNull())}" } }
                prefs.registerOnSharedPreferenceChangeListener(listener)
                listeners += prefs to listener
            }
        }
    }

    internal fun value(key: String?, now: Any?): String = when {
        key == null -> "were all cleared"
        now == null -> "was removed"
        now is Boolean || now is Number -> "is now $now"
        else -> "changed"
    }
}
