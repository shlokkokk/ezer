package com.shlok.ezer.core.engine.remote

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean

class ConnectionWatch(begin: (ConnectionWatch) -> Unit) {
    private val gone = AtomicBoolean(false)
    private val deferred = CompletableDeferred<Unit>()

    init {
        begin(this)
    }

    val isGone: Boolean get() = gone.get()

    suspend fun awaitGone() {
        deferred.await()
    }

    fun markGone() {
        if (gone.compareAndSet(false, true)) {
            deferred.complete(Unit)
        }
    }
}
