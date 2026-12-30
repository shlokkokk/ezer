package com.shlok.ezer.task

import android.content.Context
import com.shlok.ezer.core.engine.run.Outbox
import com.shlok.ezer.core.run.RunStore

interface OutboxOwner {
    val outbox: Outbox

    companion object {
        fun of(context: Context): Outbox = (context.applicationContext as? OutboxOwner)?.outbox
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement OutboxOwner")
    }
}

interface RunStoreOwner {
    val runStore: RunStore

    companion object {
        fun of(context: Context): RunStore = (context.applicationContext as? RunStoreOwner)?.runStore
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement RunStoreOwner")
    }
}
