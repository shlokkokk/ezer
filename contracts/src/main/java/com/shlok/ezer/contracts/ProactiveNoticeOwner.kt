package com.shlok.ezer.contracts

import android.content.Context
import com.shlok.ezer.core.engine.proactive.NoticeSource

/** Narrow provider of [NoticeSource] without depending on `proactive`. */
interface ProactiveNoticeOwner {
    fun noticeSource(): NoticeSource?

    companion object {
        fun ofOrNull(context: Context): ProactiveNoticeOwner? =
            context.applicationContext as? ProactiveNoticeOwner
    }
}
