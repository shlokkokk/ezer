package com.shlok.ezer.core.remote

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean

class ConnectionWatch(private val begin: (ConnectionWatch) -> Unit) {
    private val gone = CompletableDeferred<Unit>()
    private val started = AtomicBoolean(false)

    val isGone: Boolean get() = gone.isCompleted

    suspend fun awaitGone() {
        if (started.compareAndSet(false, true)) begin(this)
        gone.await()
    }

    fun markGone() {
        gone.complete(Unit)
    }
}
