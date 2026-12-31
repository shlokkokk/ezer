package com.shlok.ezer.core.engine.web.cdp

import com.shlok.ezer.core.engine.web.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class CdpEvent(val method: String, val params: JsonObject, val sessionId: String?)

/** The browser said no. */
class CdpException(val code: Int, val errorMessage: String, val method: String, val data: String? = null) :
    RuntimeException("$method: $errorMessage ($code)" + data?.let { ", $it" }.orEmpty())

class CdpConnectionClosedException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** One connection to the DevTools of a page: questions with their answers, and the events in between. */
class CdpSession internal constructor(private val ws: WebSocketConnection, eventBuffer: Int = DEFAULT_EVENT_BUFFER) : Closeable {
    private class Pending(val method: String, val answer: CompletableDeferred<JsonObject> = CompletableDeferred())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = ConcurrentHashMap<Int, Pending>()
    private val lastId = AtomicInteger()
    private val writes = Mutex()
    @Volatile private var ended: CdpConnectionClosedException? = null

    private val _events = MutableSharedFlow<CdpEvent>(extraBufferCapacity = eventBuffer, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<CdpEvent> = _events.asSharedFlow()
    private val _closed = MutableStateFlow(false)
    val closed: StateFlow<Boolean> = _closed.asStateFlow()

    /** How much the page is shrunk to fit the view. Input is given in the pixels of the shrunk page. */
    @Volatile var inputScale: Double = 1.0

    /** Where the mouse is, once it has moved. */
    @Volatile var pointer: Pair<Double, Double>? = null

    private val reader = scope.launch { readLoop() }

    suspend fun send(method: String, params: JsonObject = JsonObject(emptyMap()), sessionId: String? = null, timeoutMs: Long = DEFAULT_TIMEOUT_MS): JsonObject {
        ended?.let { throw CdpConnectionClosedException(it.message.orEmpty(), it) }
        val id = lastId.incrementAndGet()
        val call = Pending(method)
        pending[id] = call
        // It may have ended before the call was in the list.
        ended?.let { call.answer.completeExceptionally(it) }
        try {
            val message = buildJsonObject {
                put("id", id); put("method", method); put("params", params)
                if (sessionId != null) put("sessionId", sessionId)
            }
            val start = System.nanoTime()
            write(method, message.toString(), timeoutMs)
            val left = timeoutMs - (System.nanoTime() - start) / 1_000_000
            return withTimeoutOrNull(left) { call.answer.await() } ?: throw CdpTimeoutException(method, timeoutMs)
        } finally {
            pending.remove(id)
        }
    }

    /** A write that hangs has sent half a message, and nothing can follow that: the connection ends. One that only waits its turn is taken back. */
    private suspend fun write(method: String, text: String, timeoutMs: Long) {
        val begun = AtomicBoolean()
        val job = scope.async { writes.withLock { begun.set(true); ws.sendText(text) } }
        val hangs = { begun.get() && !job.isCompleted }
        fun giveUp() = end(CdpConnectionClosedException("the browser did not take $method within $timeoutMs ms"))
        try {
            withTimeoutOrNull(timeoutMs) { job.await(); true } ?: run {
                if (hangs()) giveUp()
                throw ended ?: CdpTimeoutException(method, timeoutMs)
            }
        } catch (e: CancellationException) {
            ended?.let { throw it }
            // Nobody waits any more, and the message may still get through.
            if (hangs()) scope.launch { delay(timeoutMs); if (hangs()) giveUp() }
            throw e
        } catch (e: IOException) {
            throw ended ?: if (e is CdpTimeoutException) e else CdpConnectionClosedException("CDP session closed: ${e.message}", e)
        } finally {
            job.cancel()
        }
    }

    private fun readLoop() {
        val why = try {
            while (true) handle(ws.receive() ?: break)
            CdpConnectionClosedException("CDP session closed: " + (ws.closeCode?.let { "$it ${ws.closeReason}".trim() } ?: "end of stream"))
        } catch (e: Exception) {
            CdpConnectionClosedException("CDP session closed: ${e.message}", e)
        }
        end(why)
    }

    private fun handle(text: String) {
        val message = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return
        val id = (message["id"] as? JsonPrimitive)?.intOrNull
        if (id == null) {
            message.text("method")?.let { _events.tryEmit(CdpEvent(it, message["params"] as? JsonObject ?: JsonObject(emptyMap()), message.text("sessionId"))) }
            return
        }
        val call = pending[id] ?: return
        val error = message["error"] as? JsonObject
        if (error == null) call.answer.complete(message["result"] as? JsonObject ?: JsonObject(emptyMap()))
        else call.answer.completeExceptionally(CdpException((error["code"] as? JsonPrimitive)?.intOrNull ?: 0, error.text("message").orEmpty(), call.method, error["data"]?.let { (it as? JsonPrimitive)?.contentOrNull ?: "$it" }))
    }

    /** The first reason counts. */
    @Synchronized private fun markEnded(why: CdpConnectionClosedException): Boolean = (ended == null).also { if (it) ended = why }

    private fun end(why: CdpConnectionClosedException) {
        if (markEnded(why)) tellAll(why)
        ws.abort()
        scope.cancel()
    }

    private fun tellAll(why: CdpConnectionClosedException) {
        _closed.value = true
        pending.values.forEach { it.answer.completeExceptionally(why) }
    }

    /** Says goodbye to the browser without making the caller wait for it. */
    override fun close() {
        val why = CdpConnectionClosedException("CDP session closed")
        if (!markEnded(why)) return
        tellAll(why)
        goodbyes.launch { runCatching { ws.sendClose() } }
        goodbyes.launch {
            withTimeoutOrNull(CLOSE_GRACE_MS) { reader.join() }
            ws.abort()
            scope.cancel()
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS: Long = 30_000
        const val DEFAULT_EVENT_BUFFER: Int = 1024
        private const val CLOSE_GRACE_MS = 1_000L
        private val goodbyes = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        suspend fun connect(
            transport: CdpTransport, endpoint: String, path: String, host: String = CdpDiscovery.DEFAULT_HOST, maxMessageBytes: Int = WebSocketConnection.DEFAULT_MAX_MESSAGE_BYTES,
            eventBuffer: Int = DEFAULT_EVENT_BUFFER, handshakeTimeoutMs: Long = CdpDiscovery.DEFAULT_TIMEOUT_MS,
        ): CdpSession = CdpSession(
            withStreamDeadline(handshakeTimeoutMs, "connect $path", { transport.open(endpoint) }, keepOpen = true) { WebSocketConnection.connect(it, path, host, maxMessageBytes) }, eventBuffer,
        )
    }
}
