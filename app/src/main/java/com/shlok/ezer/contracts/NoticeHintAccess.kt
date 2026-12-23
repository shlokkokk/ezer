package com.shlok.ezer.contracts

import android.content.Context
import kotlinx.coroutines.flow.Flow

/** Read notices waiting for the user, for the capsule. */
interface NoticeHintAccess {
    fun unseenCount(): Flow<Int>
    suspend fun openTalk(): String?

    interface Owner {
        val noticeHintAccess: NoticeHintAccess
    }

    companion object {
        fun of(context: Context): NoticeHintAccess =
            (context.applicationContext as? Owner)?.noticeHintAccess
                ?: error("Application (${context.applicationContext.javaClass.name}) must implement NoticeHintAccess.Owner")
    }
}
