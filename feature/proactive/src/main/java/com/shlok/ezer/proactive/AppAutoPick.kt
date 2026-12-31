package com.shlok.ezer.proactive

import android.app.Notification
import com.shlok.ezer.core.engine.proactive.NoticeFilter

internal object AppAutoPick {
    
    fun onEnable(edited: Boolean, current: Set<String>, defaultSms: String?): Set<String>? =
        if (edited || current.isNotEmpty()) null else setOfNotNull(defaultSms?.takeUnless(NoticeFilter::isSelf))

    
    fun isMessage(category: String?, template: String?): Boolean =
        category == Notification.CATEGORY_MESSAGE || template == MESSAGING_TEMPLATE

    
    fun adds(auto: Boolean, pkg: String, allowed: Set<String>, message: Boolean): Boolean =
        auto && message && pkg !in allowed && !NoticeFilter.isSelf(pkg)

    
    private const val MESSAGING_TEMPLATE = "android.app.Notification\$MessagingStyle"
}
