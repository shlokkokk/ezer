package com.shlok.ezer.contracts

import android.content.Context
import android.service.notification.StatusBarNotification

/** Narrow read-only provider of active status bar notifications for capability queries. */
interface ActiveNotificationsOwner {
    fun activeNotifications(): Array<StatusBarNotification>?

    companion object {
        fun ofOrNull(context: Context): ActiveNotificationsOwner? =
            context.applicationContext as? ActiveNotificationsOwner
    }
}
