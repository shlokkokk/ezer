package com.shlok.ezer.core.engine.mcpclient

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.io.IOException

/** The requests that wait for an answer from a stream which carries the answers of all of them. */
internal class Waiters {
    private val open = HashMap<String, CompletableDeferred<JsonObject>>()
    private var over = false

    /** Waits before [send] runs, because the answer can be faster than the end of sending. */
    suspend fun exchange(id: Long, send: suspend () -> Unit): JsonObject = coroutineScope {
        val answer = add(id)
        val sending = launch {
            try {
                send()
            } catch (e: Exception) {
                if (e.isCancel()) throw e
                answer.completeExceptionally(e)
            }
        }
        try {
            answer.await()
        } finally {
            sending.cancel()
            remove(id)
        }
    }

    private fun add(id: Long): CompletableDeferred<JsonObject> = synchronized(open) {
        CompletableDeferred<JsonObject>().also { if (over) it.completeExceptionally(ended()) else open[id.toString()] = it }
    }

    private fun remove(id: Long) = synchronized(open) { open.remove(id.toString()) }

    fun answered(message: JsonObject) {
        val id = RpcMessages.answeredId(message) ?: return
        synchronized(open) { open.remove(id) }?.complete(message)
    }

    /** For an answer that cannot be read. Without an [id] it can only be told when a single request waits. */
    fun unreadable(id: String?, reason: IOException) {
        synchronized(open) { if (id != null) open.remove(id) else open.keys.singleOrNull()?.let(open::remove) }?.completeExceptionally(reason)
    }

    /** Everybody who waits now or later gets an error at once. */
    fun endAll() {
        val left = synchronized(open) {
            over = true
            open.values.toList().also { open.clear() }
        }
        left.forEach { it.completeExceptionally(ended()) }
    }

    private fun ended() = IOException("the link ended")
}
