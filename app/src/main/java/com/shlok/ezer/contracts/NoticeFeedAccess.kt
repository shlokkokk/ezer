package com.shlok.ezer.contracts

import android.content.Context
import android.service.notification.StatusBarNotification

interface NoticeFeedAccess {
    fun keepBound(context: Context): Boolean
    fun post(context: Context, sbn: StatusBarNotification)

    interface Owner {
        val noticeFeedAccess: NoticeFeedAccess
    }
}
