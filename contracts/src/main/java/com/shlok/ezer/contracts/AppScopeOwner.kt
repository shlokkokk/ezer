package com.shlok.ezer.contracts

import android.content.Context
import kotlinx.coroutines.CoroutineScope

/** Narrow accessor for the application-wide [CoroutineScope]. */
interface AppScopeOwner {
    val appScope: CoroutineScope

    companion object {
        fun of(context: Context): CoroutineScope =
            (context.applicationContext as? AppScopeOwner)?.appScope
                ?: error("Application (${context.applicationContext.javaClass.name}) must implement AppScopeOwner")
    }
}
