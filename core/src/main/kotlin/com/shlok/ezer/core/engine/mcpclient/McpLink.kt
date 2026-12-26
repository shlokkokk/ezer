package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.engine.mcpclient.ServerSays.objects
import com.shlok.ezer.core.engine.net.scalar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException

/** The three things a task does with a server. They never throw for a fault of the server or the network, only for cancelling. */
sealed class McpCaller : McpRpcEndpoint {
    final override suspend fun call(name: String, arguments: JsonObject): McpResult {
        if (tools().none { it.name == name }) return McpResult("unknown MCP tool: $name", isError = true)
        return answer(action = true) {
            ServerSays.toolResult(rpc("tools/call", buildJsonObject { put("name", name); put("arguments", arguments) }))
        }
    }

    final override suspend fun readResource(uri: String): McpResult =
        answer { ServerSays.resourceResult(rpc("resources/read", buildJsonObject { put("uri", uri) })) }

    final override suspend fun getPrompt(name: String, arguments: JsonObject): McpResult =
        answer { ServerSays.promptResult(rpc("prompts/get", buildJsonObject { put("name", name); put("arguments", arguments) })) }

    private suspend fun answer(action: Boolean = false, ask: suspend () -> McpResult): McpResult = try {
        ask()
    } catch (e: Exception) {
        if (e.isCancel()) throw e
        val lost = action && e is McpAnswerLostException
        McpResult(e.message.orEmpty().ifBlank { e.javaClass.simpleName } + if (lost) MAY_HAVE_RUN else "", isError = true, mayHaveRun = lost)
    }

    internal companion object {
        const val MAY_HAVE_RUN = ". The action may have run on the server. Check first, do not simply repeat it."
    }
}

/** A time limit inside a callback also throws a [CancellationException], but then this coroutine itself is still wanted. */
internal suspend fun Throwable.isCancel(): Boolean = this is CancellationException && !currentCoroutineContext().isActive

/**
 * What the three kinds of links share: the handshake, the lists, the rules for lost answers and the end.
 * A link ends once, by [close] or because it broke, and then gives back what it holds.
 */
sealed class McpLink(final override val serverId: String, private val timeoutSec: Int) : McpCaller() {
    private val ids = AtomicLong()
    private val ended = AtomicBoolean()
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val waitingNotes = AtomicInteger()
    /** Characters received before the lists are complete. A server must not fill the memory with endless lists. */
    private val greeting = AtomicLong()
    @Volatile private var greeted = false
    @Volatile private var hello: JsonObject = RpcMessages.NOTHING
    private var toolList: List<McpToolDescriptor> = emptyList()
    private var resourceList: List<McpResourceDescriptor> = emptyList()
    private var promptList: List<McpPromptDescriptor> = emptyList()

    internal abstract val headers: HeaderBook

    final override val alive: Boolean get() = !ended.get()
    final override val serverName: String? get() = (hello["serverInfo"] as? JsonObject)?.scalar("name")
    final override val instructions: String? get() = hello.scalar("instructions")
    final override fun tools() = toolList
    final override fun resources() = resourceList
    final override fun prompts() = promptList

    /** Sends the request and gives the message that answers it. [trip] has to know when the first byte leaves. */
    internal abstract suspend fun exchange(id: Long, method: String, text: String, headers: Map<String, String>, trip: Trip): JsonObject

    /** Sends a message that gets no answer. */
    internal abstract suspend fun send(text: String, headers: Map<String, String>)

    /** Gives everything back. Runs once. [broken]: the other side is gone, so there is nobody to say goodbye to. */
    internal abstract fun release(broken: Boolean)

    /** No answer came in time. The link decides whether it can still be trusted. */
    internal open fun unanswered(trip: Trip) {}

    /** The protocol version the server chose. */
    internal open fun agreed(version: String) {}

    final override fun close() = end(broken = false)

    internal fun end(broken: Boolean) {
        if (!ended.compareAndSet(false, true)) return
        background.cancel()
        release(broken)
    }

    /** Off the caller's thread, and on a real clock also when the caller has a clock of its own. */
    final override suspend fun rpc(method: String, params: JsonObject): JsonObject = withContext(Dispatchers.IO) {
        val first = ownFault { headers.current() }
        try {
            once(method, params, first)
        } catch (e: McpLoginRefusedException) {
            once(method, params, ownFault { headers.after(first) } ?: throw e)
        }
    }

    internal suspend fun <T> ownFault(ask: suspend () -> T): T = try {
        ask()
    } catch (e: Exception) {
        throw when {
            e.isCancel() || e is McpClientException || e is McpOAuthException -> e
            else -> McpClientException("MCP server request failed: ${words(e)}, there is no valid login", e)
        }
    }

    private suspend fun once(method: String, params: JsonObject, headers: Map<String, String>): JsonObject {
        if (!alive) throw gone(method)
        val id = ids.incrementAndGet()
        val trip = Trip()
        val message = try {
            withTimeoutOrNull(timeoutSec * 1_000L) { exchange(id, method, RpcMessages.request(id, method, params), headers, trip) }
        } catch (e: Exception) {
            if (e.isCancel()) {
                stopWork(id, method, trip)
                throw e
            }
            // The server does not know this link any more, or it is gone.
            if (e is McpSessionLostException) end(broken = true)
            throw judged(e, method, trip)
        }
        if (message == null) {
            stopWork(id, method, trip)
            unanswered(trip)
            val late = "within $timeoutSec s"
            throw if (trip.giveUp()) McpClientException("MCP server request failed: $method could not be sent $late")
            else McpAnswerLostException("MCP server request failed: no answer to $method $late")
        }
        return RpcMessages.result(message, method)
    }

    private fun gone(method: String) = McpSessionLostException("MCP server request failed: the connection ended before $method was sent")

    private fun judged(e: Exception, method: String, trip: Trip): Exception = when {
        e is McpClientException || e is McpSessionLostException || e is McpLoginRefusedException -> e
        e is McpAnswerLostException -> e
        !trip.giveUp() -> McpAnswerLostException("MCP server request failed: ${words(e)}, $method got no answer", e)
        !alive -> gone(method)
        else -> {
            System.err.println("[MCP-EXC] $method ${e.javaClass.name}: ${e.message} cause=${e.cause} stack=${e.stackTrace.take(5).joinToString(" | ")}")
            McpClientException("MCP server request failed: ${words(e)}, $method was not sent", e)
        }
    }

    /** Tells the server that nobody waits for [id] any more. The protocol forbids it for the first message. */
    private fun stopWork(id: Long, method: String, trip: Trip) {
        if (trip.giveUp() || method == "initialize") return
        note(RpcMessages.notice("notifications/cancelled", buildJsonObject { put("requestId", id); put("reason", "no longer needed") }))
    }

    /** Sends in the background. When a server makes too many of these necessary, the rest is dropped. */
    private fun note(text: String) {
        if (waitingNotes.incrementAndGet() > MAX_WAITING_NOTES) {
            waitingNotes.decrementAndGet()
            return
        }
        background.launch {
            try {
                withTimeoutOrNull(NOTE_SEC * 1_000L) { send(text, headers.last) }
            } catch (e: Exception) {
                if (e.isCancel()) throw e
            }
        }.invokeOnCompletion { waitingNotes.decrementAndGet() }
    }

    internal fun question(message: JsonObject) {
        RpcMessages.replyTo(message)?.let(::note)
    }

    /** Every text from the server passes here first. */
    internal fun received(text: String): List<JsonObject> {
        if (!greeted && greeting.addAndGet(text.length.toLong()) > MAX_ANSWER_BYTES) throw McpTooLargeException()
        return RpcMessages.read(text)
    }

    internal suspend fun greet(clientName: String, clientVersion: String, protocolVersion: String) {
        hello = rpc("initialize", buildJsonObject {
            put("protocolVersion", protocolVersion)
            put("capabilities", RpcMessages.NOTHING)
            put("clientInfo", buildJsonObject { put("name", clientName); put("version", clientVersion) })
        })
        agreed(hello.scalar("protocolVersion")?.takeIf { it.isNotBlank() } ?: protocolVersion)
        try {
            withTimeoutOrNull(timeoutSec * 1_000L) { send(RpcMessages.notice("notifications/initialized"), ownFault { headers.current() }) }
        } catch (e: Exception) {
            // The server may still work. If not, the next request says why.
            if (e.isCancel()) throw e
        }
        toolList = pages("tools").mapNotNull(ServerSays::tool)
        resourceList = offered("resources").mapNotNull(ServerSays::resource)
        promptList = offered("prompts").mapNotNull(ServerSays::prompt)
        greeted = true
    }

    private suspend fun offered(kind: String): List<JsonObject> {
        val said = (hello["capabilities"] as? JsonObject)?.get(kind)
        if (said == null || said is JsonNull) return emptyList()
        return try {
            pages(kind)
        } catch (e: Exception) {
            if (e.isCancel()) throw e
            emptyList()
        }
    }

    private suspend fun pages(kind: String): List<JsonObject> {
        val all = mutableListOf<JsonObject>()
        val seen = mutableSetOf<String>()
        var cursor: String? = null
        do {
            val page = rpc("$kind/list", cursor?.let { JsonObject(mapOf("cursor" to JsonPrimitive(it))) } ?: RpcMessages.NOTHING)
            all += page.objects(kind)
            cursor = page.scalar("nextCursor")?.takeIf { it.isNotBlank() && seen.size < MAX_PAGES - 1 && seen.add(it) }
        } while (cursor != null)
        return all
    }

    internal companion object {
        private const val MAX_PAGES = 20
        private const val MAX_WAITING_NOTES = 16
        private const val NOTE_SEC = 10

        /** Own words only: the text of a network error can contain the address with a key in it. */
        fun words(e: Throwable): String = when (e) {
            is McpTooLargeException, is McpClientException -> e.message.orEmpty()
            is UnknownHostException -> "the address was not found"
            is ConnectException, is NoRouteToHostException -> "the server cannot be reached"
            is SSLException -> "there is no secure connection"
            is InterruptedIOException, is CancellationException -> "it took too long"
            else -> "the connection broke"
        }

        /** Greets the server. A link that does not get through it is closed, whatever the reason is. */
        suspend fun <T : McpLink> T.opened(clientName: String, clientVersion: String, protocolVersion: String, before: suspend T.() -> Unit = {}): Result<T> =
            try {
                before()
                greet(clientName, clientVersion, protocolVersion)
                Result.success(this)
            } catch (e: Throwable) {
                close()
                if (e !is Exception || e.isCancel()) throw e
                Result.failure(e)
            }
    }
}
