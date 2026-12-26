package com.shlok.ezer.core.engine.run

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

class ResourceScope {
    private class Entry(
        val context: CoroutineContext,
        val release: () -> Unit,
    )

    private val lock = Any()
    private var closed = false
    private val entries = ArrayList<Entry>()

    suspend fun <T> acquire(
        context: CoroutineContext,
        release: (T) -> Unit,
        create: suspend () -> T,
    ): T {
        val resource = create()
        val shouldReleaseNow = synchronized(lock) {
            if (closed) {
                true
            } else {
                entries.add(Entry(context) { release(resource) })
                false
            }
        }
        if (shouldReleaseNow) {
            withContext(context + NonCancellable) {
                release(resource)
            }
            throw IllegalStateException("ResourceScope is already closed")
        }
        return resource
    }

    suspend fun close() {
        val toRelease = synchronized(lock) {
            if (closed) return
            closed = true
            val snapshot = entries.toList().asReversed()
            entries.clear()
            snapshot
        }
        var firstError: Throwable? = null
        for (entry in toRelease) {
            try {
                withContext(entry.context + NonCancellable) {
                    entry.release()
                }
            } catch (t: Throwable) {
                if (firstError == null) {
                    firstError = t
                } else {
                    firstError.addSuppressed(t)
                }
            }
        }
        if (firstError != null) {
            throw firstError
        }
    }
}
