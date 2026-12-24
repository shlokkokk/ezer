package com.shlok.ezer.contracts

import android.content.Context

/** Narrow hook for [MainActivity] and receivers to trigger/resume startup services without depending on feature runtimes. */
interface AppStartupOwner {
    fun resumeSkippedAutoStart()
    fun ensureMcpRunning()
    fun ensureChannelsRunning()
    fun ensureCallsIfReady()

    companion object {
        fun of(context: Context): AppStartupOwner =
            context.applicationContext as? AppStartupOwner
                ?: error("Application (${context.applicationContext.javaClass.name}) must implement AppStartupOwner")
    }
}
