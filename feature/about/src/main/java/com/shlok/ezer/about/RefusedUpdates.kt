package com.shlok.ezer.about

import android.content.SharedPreferences
import com.shlok.ezer.download.ApkRejected

/**
 * The last update that was downloaded and refused. Without it the same file would be downloaded again on every start of the app.
 * A new file, also one under the same version, and a new installation of Ezer get a new chance.
 */
internal class RefusedUpdates(private val prefs: SharedPreferences, private val installedAt: () -> Long) {
    fun remember(release: ReleaseInfo, reason: ApkRejected.Reason) =
        prefs.edit().putString("file", id(release)).putString("reason", reason.name).apply()

    fun reason(release: ReleaseInfo): ApkRejected.Reason? {
        val name = prefs.getString("reason", null) ?: return null
        if (prefs.getString("file", null) != id(release)) return null
        return ApkRejected.Reason.entries.firstOrNull { it.name == name }
    }

    fun forget() = prefs.edit().clear().apply()

    private fun id(release: ReleaseInfo) = "${release.apkUrl} ${release.apkSize} ${release.apkDigest} ${installedAt()}"
}
