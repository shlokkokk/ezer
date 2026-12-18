package com.shlok.ezer.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.app.ActivityCompat
import com.shlok.ezer.browser.ui.findActivity

internal class PermissionDenial(
    private val prefs: String,
    private val key: String,
    private vararg val permissions: String,
) {
    fun denied(context: Context): Boolean =
        context.getSharedPreferences(prefs, Context.MODE_PRIVATE).getBoolean(key, false)

    fun record(context: Context, denied: Boolean) =
        context.getSharedPreferences(prefs, Context.MODE_PRIVATE).edit().putBoolean(key, denied).apply()

    
    fun blocked(context: Context): Boolean {
        val activity = context.findActivity() ?: return false
        return isBlocked(denied(context)) { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
    }

    
    internal fun isBlocked(denied: Boolean, showRationale: (String) -> Boolean): Boolean =
        denied && permissions.none(showRationale)
}

internal fun appDetailsIntent(context: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
