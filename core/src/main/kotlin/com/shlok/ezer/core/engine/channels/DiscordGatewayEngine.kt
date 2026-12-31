package com.shlok.ezer.core.engine.channels

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Discord Gateway v10 WebSocket session runner.
 * Handles events asynchronously on a dedicated consumer channel so slow handlers
 * never block heartbeat ACKs. Keeps resume state continuously updated.
 */
class DiscordGateway(
    private val http: OkHttpClient,
) {
    data class ResumeState(
        val sessionId: String? = null,
        val resumeGatewayUrl: String? = null,
        val seq: Int? = null,
    )

    sealed interface Event {
        data class Connected(val resumeState: ResumeState) : Event
        data class Message(val message: DiscordMessage) : Event
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun runSession(
        gatewayUrl: String,
        rawToken: String,
        resume: ResumeState = ResumeState(),
        includeGuilds: Boolean = false,
        onEvent: suspend (Event) -> Unit,
    ): ResumeState = withContext(Dispatchers.IO) {
        val token = DiscordApi.sanitizeToken(rawToken)
        val url = appendQuery(resume.resumeGatewayUrl?.takeIf { resume.sessionId != null && resume.seq != null } ?: gatewayUrl)
        val req = Request.Builder().url(url).build()

        val stateRef = AtomicReference(resume)
        val ackReceived = AtomicBoolean(true)
        val closeCodeRef = AtomicInteger(-1)
        val closedByUs = AtomicBoolean(false)
        val done = CompletableDeferred<Throwable?>()
        val frames = Channel<String>(Channel.UNLIMITED)
        val events = Channel<Event>(Channel.UNLIMITED)

        val wsRef = AtomicReference<WebSocket?>(null)
        val ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                frames.trySend(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                closeCodeRef.compareAndSet(-1, code)
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                closeCodeRef.compareAndSet(-1, code)
                frames.close()
                done.complete(null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                frames.close()
                done.complete(t)
            }
        })
        wsRef.set(ws)

        try {
            coroutineScope {
                val consumerJob = launch {
                    for (ev in events) {
                        onEvent(ev)
                    }
                }
                var heartbeatJob = launch {}
                try {
                    for (raw in frames) {
                        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
                        val op = root["op"]?.jsonPrimitive?.intOrNull ?: continue
                        val s = root["s"]?.jsonPrimitive?.intOrNull
                        if (s != null) {
                            stateRef.updateAndGet { it.copy(seq = s) }
                        }
                        when (op) {
                            OP_HELLO -> {
                                val intervalMs = root.objectOrNull("d")?.get("heartbeat_interval")?.jsonPrimitive?.longOrNull
                                    ?: DEFAULT_HEARTBEAT_MS
                                heartbeatJob.cancel()
                                heartbeatJob = launch {
                                    val firstDelay = (intervalMs / 4L).coerceIn(500L, 5_000L)
                                    delay(firstDelay)
                                    while (true) {
                                        if (!ackReceived.getAndSet(false)) {
                                            closedByUs.set(true)
                                            ws.close(4000, "Heartbeat ACK timeout")
                                            frames.close()
                                            break
                                        }
                                        val hb = buildJsonObject {
                                            put("op", OP_HEARTBEAT)
                                            val seqVal = stateRef.get().seq
                                            if (seqVal != null) put("d", seqVal) else put("d", null as Int?)
                                        }.toString()
                                        ws.send(hb)
                                        delay(intervalMs)
                                    }
                                }
                                val cur = stateRef.get()
                                if (!cur.sessionId.isNullOrBlank() && cur.seq != null) {
                                    sendResume(ws, token, cur.sessionId, cur.seq)
                                } else {
                                    sendIdentify(ws, token, includeGuilds)
                                }
                            }
                            OP_HEARTBEAT -> {
                                val hb = buildJsonObject {
                                    put("op", OP_HEARTBEAT)
                                    val seqVal = stateRef.get().seq
                                    if (seqVal != null) put("d", seqVal) else put("d", null as Int?)
                                }.toString()
                                ws.send(hb)
                            }
                            OP_HEARTBEAT_ACK -> ackReceived.set(true)
                            OP_RECONNECT -> {
                                closeCodeRef.compareAndSet(-1, 1012)
                                closedByUs.set(true)
                                ws.close(1012, "Reconnect requested")
                                break
                            }
                            OP_INVALID_SESSION -> {
                                val resumable = (root["d"] as? JsonPrimitive)?.booleanOrNull == true
                                if (resumable && stateRef.get().sessionId != null) {
                                    closedByUs.set(true)
                                    ws.close(1012, "Invalid resumable session")
                                    break
                                } else {
                                    stateRef.set(ResumeState())
                                    delay(1_500L)
                                    sendIdentify(ws, token, includeGuilds)
                                }
                            }
                            OP_DISPATCH -> {
                                val t = root["t"]?.jsonPrimitive?.contentOrNull
                                val d = root["d"] as? JsonObject ?: continue
                                when (t) {
                                    "READY" -> {
                                        val sessionId = d["session_id"]?.jsonPrimitive?.contentOrNull
                                        val resumeUrl = d["resume_gateway_url"]?.jsonPrimitive?.contentOrNull
                                        val next = stateRef.updateAndGet {
                                            it.copy(sessionId = sessionId ?: it.sessionId, resumeGatewayUrl = resumeUrl ?: it.resumeGatewayUrl)
                                        }
                                        events.trySend(Event.Connected(next))
                                    }
                                    "RESUMED" -> {
                                        events.trySend(Event.Connected(stateRef.get()))
                                    }
                                    "MESSAGE_CREATE" -> {
                                        val msg = runCatching {
                                            json.decodeFromJsonElement(DiscordMessage.serializer(), d)
                                        }.getOrNull() ?: continue
                                        if (msg.author.bot) continue
                                        if (msg.guildId != null && !includeGuilds) continue
                                        events.trySend(Event.Message(msg))
                                    }
                                }
                            }
                        }
                    }
                    events.close()
                    consumerJob.join()
                } finally {
                    heartbeatJob.cancel()
                    events.close()
                }
            }
            val failure = ChannelHttp.failureOf(done, closedByUs.get())
            if (closeCodeRef.get() == 4004) {
                throw DiscordAuthException("Discord gateway authentication failed (close 4004)")
            }
            if (failure != null) {
                throw (failure as? IOException ?: IOException(ChannelHttp.safeNetworkMessage(failure, url, token), failure))
            }
            stateRef.get()
        } catch (c: CancellationException) {
            wsRef.get()?.close(1000, "Cancelled")
            throw c
        } finally {
            wsRef.get()?.cancel()
        }
    }

    private fun sendIdentify(ws: WebSocket, token: String, includeGuilds: Boolean) {
        val intents = if (includeGuilds) GATEWAY_INTENTS or INTENT_GUILD_MESSAGES else GATEWAY_INTENTS
        val payload = buildJsonObject {
            put("op", OP_IDENTIFY)
            put(
                "d",
                buildJsonObject {
                    put("token", token)
                    put("intents", intents)
                    put(
                        "properties",
                        buildJsonObject {
                            put("os", "android")
                            put("browser", "ezer")
                            put("device", "ezer")
                        },
                    )
                },
            )
        }.toString()
        ws.send(payload)
    }

    private fun sendResume(ws: WebSocket, token: String, sessionId: String, seq: Int) {
        val payload = buildJsonObject {
            put("op", OP_RESUME)
            put(
                "d",
                buildJsonObject {
                    put("token", token)
                    put("session_id", sessionId)
                    put("seq", seq)
                },
            )
        }.toString()
        ws.send(payload)
    }

    private fun appendQuery(raw: String): String {
        val trimmed = raw.trimEnd('/')
        return if (trimmed.contains("v=10") || trimmed.contains("encoding=json")) trimmed
        else "$trimmed/?v=10&encoding=json"
    }

    companion object {
        const val GATEWAY_INTENTS = 1 shl 12
        const val INTENT_GUILD_MESSAGES = 1 shl 9

        private const val OP_DISPATCH = 0
        private const val OP_HEARTBEAT = 1
        private const val OP_IDENTIFY = 2
        private const val OP_RESUME = 6
        private const val OP_RECONNECT = 7
        private const val OP_INVALID_SESSION = 9
        private const val OP_HELLO = 10
        private const val OP_HEARTBEAT_ACK = 11
        private const val DEFAULT_HEARTBEAT_MS = 41_250L
    }
}
