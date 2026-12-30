package com.shlok.ezer.core.engine.run

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** What a task opened. [close] gives it all back, the newest first, each on the thread it was made on. */
class ResourceScope {
    private class Held(val context: CoroutineContext, val giveBack: () -> Unit)

    /** Null once the scope is closed. Guarded by the scope itself. */
    private var held: ArrayDeque<Held>? = ArrayDeque()

    /** Noted before the caller hears of it, so that a cancelled caller leaves nothing open. */
    suspend fun <T> acquire(context: CoroutineContext, release: (T) -> Unit, create: suspend () -> T): T = withContext(context) {
        val made = create()
        val noted = synchronized(this@ResourceScope) { held?.addFirst(Held(context) { release(made) }) != null }
        if (!noted) {
            release(made)
            error("resource scope already closed")
        }
        made
    }

    /** One that fails does not keep the others open. */
    suspend fun close() {
        val all = synchronized(this) { held.also { held = null } }.orEmpty()
        val problems = all.mapNotNull { runCatching { withContext(it.context + NonCancellable) { it.giveBack() } }.exceptionOrNull() }
        problems.firstOrNull()?.let { first ->
            problems.drop(1).forEach { if (it !== first) first.addSuppressed(it) }
            throw first
        }
    }
}
