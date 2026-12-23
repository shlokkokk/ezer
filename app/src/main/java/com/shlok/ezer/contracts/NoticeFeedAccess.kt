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

/** The connected notification listener, for features that keep it alive without owning it. */
interface NoticeListenerAccess {
    /** Lets the listener go if it is connected. False when it was not connected or would not let go. */
    fun unbindIfConnected(): Boolean

    interface Owner {
        val noticeListenerAccess: NoticeListenerAccess
    }
}
