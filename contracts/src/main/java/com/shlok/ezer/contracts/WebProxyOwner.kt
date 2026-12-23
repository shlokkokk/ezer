package com.shlok.ezer.contracts

import android.content.Context

/** Points web pages at the saved proxy, without the settings store knowing the web layer. */
interface WebProxyOwner {
    fun applyWebProxy()

    companion object {
        fun of(context: Context): WebProxyOwner =
            context.applicationContext as? WebProxyOwner
                ?: error("the Application (${context.applicationContext.javaClass.name}) must implement WebProxyOwner")
    }
}
