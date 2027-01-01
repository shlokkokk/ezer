package com.shlok.ezer.about

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import com.shlok.ezer.contracts.AppIntentExtras
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.about

/** Says that an update is downloaded while the app is not on the screen. A tap opens the page with the install button. */
internal object UpdateNotice {
    private const val CHANNEL = "app_update"
    private const val ID = 90_130

    fun allowed(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** False when it could not be shown, so it can be told another time. */
    fun show(context: Context, release: ReleaseInfo): Boolean {
        if (!allowed(context)) return false
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.putExtra(AppIntentExtras.EXTRA_OPEN_UPDATE, true) ?: return false
        return runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, S.about.updateChannel, NotificationManager.IMPORTANCE_DEFAULT).apply { setShowBadge(true) })
            manager.notify(ID, Notification.Builder(context, CHANNEL)
                .setSmallIcon(DesignR.drawable.ic_notification)
                .setContentTitle(S.about.updateNoticeTitle(version = release.version))
                .setContentText(S.about.updateNoticeText)
                .setCategory(Notification.CATEGORY_RECOMMENDATION)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, ID, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                .build())
        }.onFailure { EzerLog.w("EzerAutoUpdate", "Could not say that the update is ready", it) }.isSuccess
    }

    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(ID)

    fun onScreen(): Boolean = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance ==
        ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
}
