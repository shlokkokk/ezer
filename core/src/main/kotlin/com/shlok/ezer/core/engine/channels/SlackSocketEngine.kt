package com.shlok.ezer.core.engine.channels

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

/**
 * Slack Socket Mode WebSocket session runner.
 * Confirms every envelope ONLY after [onEvent] returns, so storage failures trigger redelivery.
 */
class SlackSocket(
    private val http: OkHttpClient,
) {
    sealed interface Event {
        data object Connected : Event
        data class Message(val message: SlackMessage) : Event
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun runSession(
        socketUrl: String,
        includeMentions: Boolean = false,
        onEvent: suspend (Event) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(socketUrl).build()
        val frames = Channel<String>(Channel.UNLIMITED)
        val done = CompletableDeferred<Throwable?>()
        val wsRef = AtomicReference<WebSocket?>(null)

        val ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                frames.trySend(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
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
            var closedByUs = false
            var disabledReason: String? = null
            for (raw in frames) {
                val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
                val type = root["type"]?.jsonPrimitive?.contentOrNull
                val envelopeId = root["envelope_id"]?.jsonPrimitive?.contentOrNull

                when (type) {
                    "hello" -> onEvent(Event.Connected)
                    "disconnect" -> {
                        val reason = root["reason"]?.jsonPrimitive?.contentOrNull
                        if (reason == "link_disabled") {
                            disabledReason = "Slack socket mode link disabled"
                        }
                        closedByUs = true
                        ws.close(1000, "Disconnect requested")
                        break
                    }
                    "events_api" -> {
                        val payload = root["payload"] as? JsonObject
                        val eventObj = payload?.get("event") as? JsonObject
                        // One that cannot be read is confirmed like a filtered one, or Slack would send it again and again.
                        val message = eventObj?.let { runCatching { parseEventMessage(it, payload, includeMentions) }.getOrNull() }
                        if (message != null) {
                            // Confirm envelope ONLY after onEvent succeeds.
                            onEvent(Event.Message(message))
                        }
                        if (!envelopeId.isNullOrBlank()) {
                            ack(ws, envelopeId)
                        }
                    }
                    else -> {
                        if (!envelopeId.isNullOrBlank()) {
                            ack(ws, envelopeId)
                        }
                    }
                }
            }
            if (disabledReason != null) {
                throw SlackSocketDisabledException(disabledReason)
            }
            val failure = ChannelHttp.failureOf(done, closedByUs)
            if (failure != null) {
                throw (failure as? IOException ?: IOException(ChannelHttp.safeNetworkMessage(failure, socketUrl), failure))
            }
        } catch (c: CancellationException) {
            wsRef.get()?.close(1000, "Cancelled")
            throw c
        } finally {
            wsRef.get()?.cancel()
        }
    }

    private fun parseEventMessage(
        eventObj: JsonObject,
        payload: JsonObject,
        includeMentions: Boolean,
    ): SlackMessage? {
        val type = eventObj["type"]?.jsonPrimitive?.contentOrNull ?: return null
        val channelType = when (type) {
            "message" -> {
                val ct = eventObj["channel_type"]?.jsonPrimitive?.contentOrNull
                if (ct != "im") return null
                "im"
            }
            SLACK_MENTION -> {
                if (!includeMentions) return null
                SLACK_MENTION
            }
            else -> return null
        }
        val subtype = eventObj["subtype"]?.jsonPrimitive?.contentOrNull
        if (subtype != null && subtype != "file_share") return null
        if (!eventObj["bot_id"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) return null
        val userId = eventObj["user"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val channelId = eventObj["channel"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val ts = eventObj["ts"]?.jsonPrimitive?.contentOrNull.orEmpty()
        // Not the id of the envelope: that one is new each time Slack sends the same message again.
        val eventId = payload["event_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: eventObj["client_msg_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: "$channelId:$ts"
        val files = (eventObj["files"] as? JsonArray)?.mapNotNull { el ->
            runCatching { json.decodeFromJsonElement(SlackFile.serializer(), el) }.getOrNull()
        }.orEmpty()
        return SlackMessage(
            eventId = eventId,
            channelId = channelId,
            channelType = channelType,
            userId = userId,
            teamId = payload["team_id"]?.jsonPrimitive?.contentOrNull ?: eventObj["team"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            text = eventObj["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            ts = ts,
            threadTs = eventObj["thread_ts"]?.jsonPrimitive?.contentOrNull,
            files = files,
        )
    }

    private fun ack(ws: WebSocket, envelopeId: String) {
        val body = buildJsonObject {
            put("envelope_id", envelopeId)
        }.toString()
        ws.send(body)
    }
}
