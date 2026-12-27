package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.ConnectionWatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive

/** Why nobody waits for the answer any more. */
internal sealed interface End {
    data object HungUp : End
    /** The request was dropped on the way, or the connection through the relay was lost. We cannot tell which. */
    data object Interrupted : End
    class Cancelled(val reason: String) : End
}

internal class StoppedWaiting(val end: End) : Exception()

/** Waits for the desk as long as the other side does. */
internal class Waiting(private val clock: () -> Long, private val dispatcher: CoroutineDispatcher) {
    /**
     * Blocks until [work] is done. If the other side stops first, [work] is cancelled and [StoppedWaiting] is thrown.
     * [ended] hears after how many milliseconds which of the two happened: null means that the other side was still there.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun <T> run(watch: ConnectionWatch?, cancelled: Deferred<String>, ended: (End?, Long) -> Unit, work: suspend () -> T): T {
        // Not a child of the waiting below: work that ignores its cancellation must not keep this thread.
        val scope = CoroutineScope(dispatcher + Job())
        val started = clock()
        val job = scope.async { work() }
        val end = try {
            runBlocking { firstEnd(job, watch, cancelled) }
        } catch (_: InterruptedException) {
            End.Interrupted
        } finally {
            scope.cancel()
        }
        val after = clock() - started
        if (end == null) return job.getCompleted().also { ended(null, after) }
        // The mark comes back at the end. With it nothing below could wait or write a file.
        val marked = Thread.interrupted() || end is End.Interrupted
        try {
            runBlocking { withTimeoutOrNull(CLEANUP_MS) { job.join() } }
            ended(end, after)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            if (marked) Thread.currentThread().interrupt()
        }
        throw StoppedWaiting(end)
    }

    private suspend fun CoroutineScope.firstEnd(job: Deferred<*>, watch: ConnectionWatch?, cancelled: Deferred<String>): End? {
        val gone = watch?.let { launch { it.awaitGone() } }
        try {
            return select {
                job.onJoin { null }
                gone?.onJoin?.invoke { End.HungUp }
                cancelled.onAwait { End.Cancelled(it) }
            }
        } finally {
            gone?.cancel()
        }
    }

    private companion object {
        const val CLEANUP_MS = 1_000L
    }
}

/** The calls that wait right now, so that a cancel message can find its call. */
internal class RunningCalls {
    private class Open(val owner: String, val id: JsonPrimitive, val cancelled: CompletableDeferred<String>)
    private val open = ArrayList<Open>()

    fun <T> track(owner: String, id: JsonPrimitive, call: (Deferred<String>) -> T): T {
        val mine = Open(owner, id, CompletableDeferred())
        synchronized(open) { open += mine }
        try { return call(mine.cancelled) } finally { synchronized(open) { open -= mine } }
    }

    /** Two windows of one app may use the same id at once. Then we cannot know which is meant, and both go on. */
    fun cancel(owner: String, id: JsonPrimitive, reason: String) {
        synchronized(open) { open.filter { it.owner == owner && it.id == id } }.singleOrNull()?.cancelled?.complete(reason)
    }
}
