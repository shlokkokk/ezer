package com.shlok.ezer.core.engine.remote

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean

/** Tells a request that takes long when its client has hung up. Watching costs a thread, so [begin] waits for the first who asks. */
class ConnectionWatch(private val begin: (ConnectionWatch) -> Unit) {
    private val watching = AtomicBoolean(false)
    private val gone = CompletableDeferred<Unit>()

    val isGone: Boolean get() = gone.isCompleted

    suspend fun awaitGone() {
        if (!watching.getAndSet(true)) begin(this)
        gone.await()
    }

    fun markGone() {
        gone.complete(Unit)
    }
}
