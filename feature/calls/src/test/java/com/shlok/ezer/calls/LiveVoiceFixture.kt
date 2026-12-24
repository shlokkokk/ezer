package com.shlok.ezer.calls
import com.shlok.ezer.voice.*

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals

internal val JsonObject.type get() = getValue("type").jsonPrimitive.content

/** A real local WebSocket speaking the OpenAI Realtime dialect; no credentials, provider calls or carrier calls. */
internal class LiveVoiceFixture(val server: MockWebServer, val client: LiveVoiceClient, scope: CoroutineScope) : CoroutineScope by scope {
    val credentials = LiveVoiceCredentials(apiKey = "local-test-key")
    val messages = Channel<JsonObject>(Channel.UNLIMITED)
    val socket = CompletableDeferred<WebSocket>()

    suspend fun peer() = withTimeout(3_000) { socket.await() }
    suspend fun nextMessage() = withTimeout(3_000) { messages.receive() }

    suspend fun connect(config: LiveVoiceConfig = LiveVoiceConfig()): LiveVoiceSession {
        val session = client.connect(credentials, config)
        assertEquals("session.update", nextMessage().type)
        return session
    }

    suspend fun finish(session: LiveVoiceSession) {
        session.close()
        withTimeout(3_000) { session.awaitClosed() }
    }
}

/** Sends every api.openai.com request to [server], so the client runs with its production endpoint. */
internal fun localOpenAi(server: MockWebServer): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
    val request = chain.request()
    assertEquals("api.openai.com", request.url.host)
    chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath + "?" + request.url.encodedQuery)).build())
}.build()

internal suspend fun withLiveVoiceServer(block: suspend (MockWebServer, OkHttpClient) -> Unit) {
    val server = MockWebServer().apply { start() }
    val http = localOpenAi(server)
    try {
        block(server, http)
    } finally {
        http.dispatcher.executorService.shutdownNow()
        http.connectionPool.evictAll()
        server.shutdown()
    }
}

internal suspend fun liveVoiceFixture(
    ackSession: Boolean = true,
    ackConfig: Boolean = true,
    connectTimeoutMs: Long = 3_000,
    block: suspend LiveVoiceFixture.() -> Unit,
) = withLiveVoiceServer { server, http ->
    coroutineScope {
        val client = LiveVoiceClient(http, OpenAiCallProtocol.ENDPOINT, connectTimeoutMs, 250)
        val fixture = LiveVoiceFixture(server, client, this)
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                fixture.socket.complete(webSocket)
                if (ackSession) webSocket.send("""{"type":"session.created"}""")
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = Json.parseToJsonElement(text).jsonObject
                check(fixture.messages.trySend(frame).isSuccess)
                if (frame.type == "session.update" && ackConfig) webSocket.send("""{"type":"session.updated"}""")
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
        }))
        fixture.block()
    }
}

/** Everything the session publishes for [frames]. */
internal suspend fun observeFrames(frames: List<String>): List<LiveVoiceEvent> {
    var result = emptyList<LiveVoiceEvent>()
    val end = "[end of frames]"
    liveVoiceFixture {
        val session = connect()
        val peer = peer()
        frames.forEach { peer.send(it) }
        peer.send("""{"type":"response.output_text.delta","delta":"$end"}""")
        result = withTimeout(3_000) {
            session.events.takeWhile { it != LiveVoiceEvent.AssistantTranscript(end) }.toList()
        }
        finish(session)
    }
    return result
}

internal fun toolCall(id: String, name: String, arguments: String) = buildJsonObject {
    put("type", "function_call")
    put("call_id", id)
    put("name", name)
    put("arguments", arguments)
}

internal fun toolResponse(responseId: String?, vararg calls: JsonObject) = buildJsonObject {
    put("type", "response.done")
    put("response", buildJsonObject {
        if (responseId != null) put("id", responseId)
        put("status", "completed")
        put("output", JsonArray(calls.toList()))
    })
}.toString()
