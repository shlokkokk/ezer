package com.shlok.ezer.core.engine.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.net.InetAddress
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.random.Random

enum class RelayState { Off, Connecting, Online, Offline, Unauthorized, Incompatible, Replaced }

@Serializable
data class RelayFrame(
    val type: String,
    val id: String = "",
    val method: String = "",
    val path: String = "",
    val headers: Map<String, String> = emptyMap(),
    val body: String = "",
    val status: Int = 0,
    val query: String = "",
    val client: String = "",
)

class RelayClient(
    private val scope: CoroutineScope,
    private val handle: (HttpRequest) -> HttpResponse,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(PING_S, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
    private val allowLoopbackHttp: Boolean = false,
    private val reconnectDelay: suspend (Long) -> Unit = { delay(it) },
    private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val random: Random = Random.Default,
) {
    private val mutable = MutableStateFlow(RelayState.Off)
    val state: StateFlow<RelayState> = mutable.asStateFlow()

    private val networkChanges = Channel<Unit>(Channel.CONFLATED)
    private var runner: Job? = null
    private var current: Session? = null
    private var identity: String? = null

    @Synchronized
    fun networkChanged() {
        networkChanges.trySend(Unit)
    }

    @Synchronized
    fun start(pairing: RelayPairing) {
        val nextId = "${pairing.gateway}|${pairing.deviceToken}"
        if (identity == nextId && runner?.isActive == true) return
        stop()
        identity = nextId
        val wsUrl = try {
            val base = RelayGateway.parse(pairing.gateway, allowLoopbackHttp)
            val httpUrl = base.newBuilder().encodedPath("/device").build().toString()
            if (base.scheme == "https") {
                "wss" + httpUrl.removePrefix("https")
            } else {
                "ws" + httpUrl.removePrefix("http")
            }
        } catch (_: Exception) {
            mutable.value = RelayState.Offline
            return
        }
        runner = scope.launch {
            var attempts = 0
            while (true) {
                mutable.value = RelayState.Connecting
                val sessionScope = CoroutineScope(coroutineContext + SupervisorJob())
                val session = Session(sessionScope)
                synchronized(this@RelayClient) { current = session }
                val req = Request.Builder()
                    .url(wsUrl)
                    .header("Authorization", "Bearer ${pairing.deviceToken}")
                    .header("Sec-WebSocket-Protocol", "$PROTOCOL, $PROTOCOL_V2")
                    .build()
                val ws = http.newWebSocket(req, session)
                session.socket = ws
                val fatal = session.finished.await()
                session.dispose()
                if (fatal) {
                    when {
                        session.incompatible -> mutable.value = RelayState.Incompatible
                        session.replaced -> mutable.value = RelayState.Replaced
                        else -> mutable.value = RelayState.Unauthorized
                    }
                    return@launch
                }
                if (session.lasted(STEADY_MS)) {
                    attempts = 0
                } else {
                    attempts = (attempts + 1).coerceAtMost(6)
                }
                mutable.value = RelayState.Offline
                val backoff = minOf(60_000L, 1_000L shl attempts) + random.nextInt(0, 500)
                val delayJob = launch { reconnectDelay(backoff) }
                val wokeByNet = select<Boolean> {
                    delayJob.onJoin { false }
                    networkChanges.onReceive { true }
                }
                delayJob.cancel()
                if (wokeByNet) attempts = 0
            }
        }
    }

    @Synchronized
    fun stop() {
        identity = null
        current?.dispose()
        current = null
        runner?.cancel()
        runner = null
        mutable.value = RelayState.Off
    }

    private inner class Session(val workers: CoroutineScope) : WebSocketListener() {
        val finished = CompletableDeferred<Boolean>()
        var socket: WebSocket? = null
        var incompatible = false
        var replaced = false
        @Volatile private var closingFatal: Boolean? = null
        private var openedAt = 0L
        private val seen = HashSet<String>()
        private val jobs = LinkedHashMap<String, Job>()

        private fun closeGracefully(webSocket: WebSocket, code: Int, reason: String, fatal: Boolean) {
            closingFatal = fatal
            if (!webSocket.close(code, reason)) {
                finished.complete(fatal)
            }
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            val proto = response.header("Sec-WebSocket-Protocol")
            if (proto != PROTOCOL && proto != PROTOCOL_V2) {
                incompatible = true
                closeGracefully(webSocket, 1002, "incompatible", fatal = true)
                return
            }
            openedAt = monotonicMs()
            mutable.value = RelayState.Online
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            closeGracefully(webSocket, 1003, "binary not supported", fatal = false)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text.length > MAX_FRAME) {
                closeGracefully(webSocket, 1009, "frame too large", fatal = false)
                return
            }
            val frame = try {
                json.decodeFromString<RelayFrame>(text)
            } catch (_: Exception) {
                return
            }
            when (frame.type) {
                "cancel" -> synchronized(jobs) {
                    jobs.remove(frame.id)?.cancel()
                }
                "request" -> handleRequestFrame(webSocket, frame)
            }
        }

        private fun handleRequestFrame(webSocket: WebSocket, frame: RelayFrame) {
            if (!ID_RE.matches(frame.id)) {
                closeGracefully(webSocket, 1008, "Invalid relay message", fatal = true)
                return
            }
            if (frame.method !in ALLOWED_METHODS || !relayPath(frame.path)) {
                closeGracefully(webSocket, 1008, "Invalid relay message", fatal = true)
                return
            }
            if (frame.query.length > MAX_QUERY || frame.query.indexOf('\r') >= 0 || frame.query.indexOf('\n') >= 0) {
                closeGracefully(webSocket, 1008, "Invalid relay message", fatal = true)
                return
            }
            if (frame.query.indexOf('#') >= 0) {
                sendRaw(webSocket, frame.id, 400, """{"error":"invalid_query"}""")
                return
            }
            if (!validHeaders(frame.headers)) {
                closeGracefully(webSocket, 1008, "Invalid relay message", fatal = true)
                return
            }
            if (!CLIENT_RE.matches(frame.client)) {
                closeGracefully(webSocket, 1008, "Invalid relay message", fatal = true)
                return
            }
            val bodyBytes = try {
                if (frame.body.isEmpty()) ByteArray(0) else Base64.getDecoder().decode(frame.body)
            } catch (_: IllegalArgumentException) {
                return
            }
            if (bodyBytes.size > MAX_BODY) return

            val dup = synchronized(jobs) {
                if (!seen.add(frame.id)) {
                    true
                } else {
                    if (seen.size > MAX_SEEN) {
                        closeGracefully(webSocket, 1001, "rotate", fatal = false)
                        return
                    }
                    false
                }
            }
            if (dup) {
                closeGracefully(webSocket, 1008, "duplicate request id", fatal = true)
                return
            }
            val busy = synchronized(jobs) { jobs.size >= MAX_JOBS }
            if (busy) {
                sendRaw(webSocket, frame.id, 429, """{"error":"device_busy"}""")
                return
            }
            val req = HttpRequest(
                method = frame.method,
                path = frame.path,
                headers = frame.headers,
                body = bodyBytes,
                remote = ANY_LOCAL,
                query = frame.query,
                source = "relay|${frame.client}",
            )
            val job = workers.launch(start = CoroutineStart.LAZY) {
                val resp = try {
                    runInterruptible { handle(req) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    HttpResponse.json(500, """{"error":"request_failed"}""")
                } finally {
                    synchronized(jobs) { jobs.remove(frame.id) }
                }
                reply(webSocket, frame.id, resp)
            }
            synchronized(jobs) { jobs[frame.id] = job }
            job.start()
        }

        private fun reply(webSocket: WebSocket, id: String, resp: HttpResponse) {
            if (resp.body.size > MAX_BODY) {
                sendRaw(webSocket, id, 502, """{"error":"response_too_large"}""")
                return
            }
            val filtered = resp.headers.mapKeys { it.key.lowercase() }.filterKeys { it in RESPONSE_HEADERS }
            val out = RelayFrame(
                type = "response",
                id = id,
                status = resp.status,
                headers = filtered,
                body = Base64.getEncoder().encodeToString(resp.body),
            )
            webSocket.send(json.encodeToString(out))
        }

        private fun sendRaw(webSocket: WebSocket, id: String, status: Int, jsonBody: String) {
            val out = RelayFrame(
                type = "response",
                id = id,
                status = status,
                headers = mapOf("Content-Type" to "application/json; charset=utf-8"),
                body = Base64.getEncoder().encodeToString(jsonBody.toByteArray(Charsets.UTF_8)),
            )
            webSocket.send(json.encodeToString(out))
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
            handleCloseCode(code)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            handleCloseCode(code)
        }

        private fun handleCloseCode(code: Int) {
            val pending = closingFatal
            if (pending != null) {
                finished.complete(pending)
                return
            }
            when (code) {
                1008 -> finished.complete(true)
                4001 -> {
                    replaced = true
                    finished.complete(true)
                }
                else -> finished.complete(false)
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val pending = closingFatal
            if (pending != null) {
                finished.complete(pending)
                return
            }
            val code = response?.code
            if (code == 401 || code == 403) {
                finished.complete(true)
            } else if (code == 426) {
                incompatible = true
                finished.complete(true)
            } else {
                finished.complete(false)
            }
        }

        fun lasted(ms: Long): Boolean = openedAt > 0L && monotonicMs() - openedAt >= ms

        fun dispose() {
            socket?.cancel()
            socket = null
            workers.cancel()
        }
    }

    companion object {
        const val PROTOCOL = "ezer-relay.v3"
        const val PROTOCOL_V2 = "ezer-relay.v2"
        const val MAX_BODY = 1_048_576
        private const val MAX_FRAME = 2 * 1_048_576
        private const val MAX_QUERY = 8192
        private const val MAX_HEADERS = 16
        private const val MAX_HEADER_BYTES = 8192
        private const val MAX_JOBS = 8
        private const val MAX_SEEN = 4096
        private const val PING_S = 25L
        private const val STEADY_MS = 30_000L

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        private val ID_RE = Regex("^[A-Za-z0-9_-]{16,64}$")
        private val CLIENT_RE = Regex("^[0-9A-Fa-f.:/]{0,64}$")
        private val ALLOWED_METHODS = setOf("GET", "POST", "DELETE")
        private val ANY_LOCAL = InetAddress.getByName("0.0.0.0")

        private val REQUEST_HEADERS = setOf(
            "authorization", "origin", "x-ezer-client", "content-type", "accept",
            "mcp-protocol-version", "mcp-method", "mcp-name", "mcp-session-id",
            "last-event-id", "accept-language",
        )
        private val RESPONSE_HEADERS = setOf(
            "content-type", "allow", "retry-after", "www-authenticate",
            "mcp-protocol-version", "location",
        )

        private fun relayPath(path: String): Boolean =
            path == "/mcp" || path == "/api/v1" || path.startsWith("/api/v1/") || RemoteOAuth.owns(path)

        private fun validHeaders(headers: Map<String, String>): Boolean {
            if (headers.size > MAX_HEADERS) return false
            var total = 0
            for ((k, v) in headers) {
                if (k.lowercase() !in REQUEST_HEADERS) return false
                if (k.indexOf('\r') >= 0 || k.indexOf('\n') >= 0 || v.indexOf('\r') >= 0 || v.indexOf('\n') >= 0) return false
                total += k.length + v.length
                if (total > MAX_HEADER_BYTES) return false
            }
            return true
        }
    }
}
