package com.shlok.ezer.contracts

import android.content.Context

/** Narrow query for whether interactive teaching currently blocks background tasks. */
interface TeachBlockOwner {
    fun teachingBlocksTasks(): Boolean

    companion object {
        fun ofOrNull(context: Context): TeachBlockOwner? =
            context.applicationContext as? TeachBlockOwner
    }
}
