package com.shlok.ezer.about

import android.content.SharedPreferences

/** What a download would cost on the network the phone uses now. */
enum class UpdateNetwork { Free, MobileData, Limited }

/** When somebody is asked whether an update may come over mobile data: once a day, and never again for a version they said no to. */
internal class DataQuestion(private val prefs: SharedPreferences, private val now: () -> Long = System::currentTimeMillis) {
    fun mayAsk(release: ReleaseInfo): Boolean {
        if (release.apkUrl == null || prefs.getString("dataNo", null) == release.apkUrl) return false
        // A clock that was set back must not silence the question.
        return prefs.getString("dataAsked", null) != release.apkUrl || now() - prefs.getLong("dataAskedAt", 0) !in 0 until DAY_MS
    }

    fun asked(release: ReleaseInfo) = prefs.edit().putString("dataAsked", release.apkUrl).putLong("dataAskedAt", now()).apply()

    fun saidNo(release: ReleaseInfo) = prefs.edit().putString("dataNo", release.apkUrl).apply()

    private companion object {
        const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}
