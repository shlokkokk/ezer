package com.shlok.ezer.voice

import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** A local server that speaks the Live API as the real one was seen to do; no key and no network. */
class GeminiLiveSessionTest {
    private class Service(val settings: (WebSocket) -> Unit = { it.frame("""{"setupComplete":{}}""") }) : Dispatcher() {
        val frames = LinkedBlockingQueue<JsonObject>()
        val lines = LinkedBlockingQueue<WebSocket>()
        @Volatile var keyCheck = 200

        override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.getHeader("Upgrade") == null) return MockResponse().setResponseCode(keyCheck)
            return MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val frame = Json.parseToJsonElement(text).jsonObject
                    frames.put(frame)
                    if ("setup" in frame) { settings(webSocket); lines.put(webSocket) }
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
            })
        }

        fun next(kind: String): JsonObject {
            while (true) {
                val frame = frames.poll(3, TimeUnit.SECONDS) ?: error("no $kind")
                frame[kind]?.let { return it.jsonObject }
            }
        }

        fun nothing(kind: String) = assertTrue("unexpected $kind", generateSequence { frames.poll(150, TimeUnit.MILLISECONDS) }.none { kind in it })
    }

    private class Call(val service: Service, val session: GeminiLiveSession, val line: WebSocket, val events: Channel<LiveVoiceEvent>) {
        suspend fun next(): LiveVoiceEvent = withTimeout(3_000) { events.receive() }
        suspend fun expect(vararg wanted: LiveVoiceEvent) = wanted.forEach { assertEquals(it, next()) }
        fun send(content: String) = line.frame("""{"serverContent":$content}""")
    }

    private fun call(
        timing: GeminiLiveTiming = GeminiLiveTiming(rejoinAgainMs = 0, tickMs = 20), config: LiveVoiceConfig = CONFIG, block: suspend Call.() -> Unit,
    ) = runBlocking {
        served { service, client ->
            val session = client(timing).connect(LiveVoiceCredentials("test-key"), config)
            val events = Channel<LiveVoiceEvent>(Channel.UNLIMITED)
            val reader = launch(Dispatchers.Default) { session.events.collect { events.trySend(it) } }
            Call(service, session, service.lines.poll(3, TimeUnit.SECONDS)!!, events).block()
            session.close()
            withTimeout(3_000) { session.awaitClosed(); reader.join() }
        }
    }

    private suspend fun served(service: Service = Service(), block: suspend (Service, (GeminiLiveTiming) -> GeminiLiveClient) -> Unit) {
        val server = MockWebServer().apply { dispatcher = service; start() }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val asked = chain.request()
            chain.proceed(asked.newBuilder().url(server.url(asked.url.encodedPath)).build())
        }.build()
        try { block(service) { GeminiLiveClient(http, GeminiLiveProtocol.ENDPOINT, 2_000, it) } } finally {
            http.dispatcher.executorService.shutdownNow()
            server.shutdown()
        }
    }

    @Test fun `settings name the model, the voice and the tools`() = call {
        val setup = service.next("setup")
        assertEquals("models/gemini-4-live", setup.getValue("model").jsonPrimitive.content)
        assertTrue("Puck" in setup.getValue("generationConfig").toString())
        val tools = setup.getValue("tools").jsonArray.single().jsonObject.getValue("functionDeclarations").jsonArray.map { it.jsonObject }
        assertEquals(LiveVoiceProtocol.deskToolNames, tools.map { it.getValue("name").jsonPrimitive.content }.toSet())
        assertTrue(tools.all { "parametersJsonSchema" in it && "type" !in it })
        assertEquals(emptySet<String>(), setup.getValue("sessionResumption").jsonObject.keys)
    }

    @Test fun `only the older models are told not to think`() {
        fun thinking(model: String) = "thinkingConfig" in GeminiLiveProtocol.setup(CONFIG.copy(model = model), null)
        assertTrue(thinking("gemini-2.5-flash-native-audio-latest"))
        assertFalse(thinking("gemini-4-live") || thinking("gemini-3.1-flash-live-preview"))
    }

    @Test fun `a spoken question is answered`() = call {
        session.sendPcm16(ByteArray(640))
        assertEquals("audio/pcm;rate=16000", service.next("realtimeInput").getValue("audio").jsonObject.getValue("mimeType").jsonPrimitive.content)
        line.frame("""{"voiceActivity":{"type":"ACTIVITY_START"}}""")
        send("""{"inputTranscription":{"text":"What is"}}""")
        send("""{"inputTranscription":{"text":" the time?"}}""")
        line.frame("""{"voiceActivity":{"type":"ACTIVITY_END"}}""")
        send("""{"modelTurn":{"parts":[{"text":"a thought"},{"inlineData":{"data":"$SOUND"}}]},"outputTranscription":{"text":"Noon."}}""")
        send("""{"generationComplete":true}""")
        send("""{"turnComplete":true}""")
        expect(LiveVoiceEvent.UserSpeaking, LiveVoiceEvent.InputAudioCommitted, LiveVoiceEvent.UserTranscript("What is the time?", true), LiveVoiceEvent.UserSpeechEnded)
        expect(LiveVoiceEvent.AssistantTranscript("Noon."), LiveVoiceEvent.AssistantAudioStarted)
        assertEquals(4, (next() as LiveVoiceEvent.Audio).pcm.size)
        expect(LiveVoiceEvent.AssistantTextEnded, LiveVoiceEvent.AssistantAudioEnded)
    }

    @Test fun `models that only send words start a turn with the first one and end it with the answer`() = call {
        send("""{"inputTranscription":{"text":" Hello"}}""")
        send("""{"modelTurn":{"parts":[{"inlineData":{"data":"$SOUND"}}]}}""")
        send("""{"inputTranscription":{"text":" there"}}""")
        expect(LiveVoiceEvent.UserSpeaking, LiveVoiceEvent.UserTranscript("Hello", true), LiveVoiceEvent.UserSpeechEnded, LiveVoiceEvent.AssistantAudioStarted)
        assertTrue(next() is LiveVoiceEvent.Audio)
        // Words that come late do not cut off the answer.
        expect(LiveVoiceEvent.UserTranscript("there", true))
    }

    @Test fun `what arrives of an answer the user spoke over is not heard`() = call {
        var spoken: Boolean? = null
        session.sendNotice("Done.") { spoken = it }
        service.next("realtimeInput")
        send("""{"modelTurn":{"parts":[{"inlineData":{"data":"$SOUND"}}]}}""")
        line.frame("""{"voiceActivity":{"type":"ACTIVITY_START"}}""")
        send("""{"modelTurn":{"parts":[{"inlineData":{"data":"$SOUND"}}]}}""")
        send("""{"interrupted":true}""")
        send("""{"turnComplete":true}""")
        send("""{"inputTranscription":{"text":"Wait"}}""")
        line.frame("""{"voiceActivity":{"type":"ACTIVITY_END"}}""")
        expect(LiveVoiceEvent.AssistantAudioStarted)
        assertTrue(next() is LiveVoiceEvent.Audio)
        expect(LiveVoiceEvent.UserSpeaking, LiveVoiceEvent.AssistantInterrupted, LiveVoiceEvent.InputAudioCommitted, LiveVoiceEvent.UserTranscript("Wait", true))
        assertEquals(false, spoken)
    }

    @Test fun `notes and notices wait for a quiet moment`() = call {
        send("""{"modelTurn":{"parts":[{"inlineData":{"data":"$SOUND"}}]}}""")
        expect(LiveVoiceEvent.AssistantAudioStarted)
        val spoken = CompletableDeferred<Boolean>()
        assertTrue(session.sendContext("It rains."))
        assertTrue(session.sendNotice("Done.") { spoken.complete(it) })
        service.nothing("clientContent")
        send("""{"generationComplete":true,"turnComplete":true}""")
        assertEquals("false", service.next("clientContent").getValue("turnComplete").jsonPrimitive.content)
        assertTrue("Done." in service.next("realtimeInput").toString())
        send("""{"modelTurn":{"parts":[{"inlineData":{"data":"$SOUND"}}]}}""")
        send("""{"generationComplete":true,"turnComplete":true}""")
        while (next() != LiveVoiceEvent.AssistantAudioEnded) Unit
        while (next() != LiveVoiceEvent.AssistantAudioEnded) Unit
        // The answer comes right after the event, not with it.
        assertEquals(true, withTimeout(3_000) { spoken.await() })
    }

    @Test fun `tool calls run once and go back together`() = call {
        val frame = """{"toolCall":{"functionCalls":[{"id":"a","name":"cancel_task","args":{"task_id":"1","words":"stop"}},{"id":"b","name":"rm","args":{}}]}}"""
        line.frame(frame)
        line.frame(frame)
        assertEquals("a", (next() as LiveVoiceEvent.FunctionCall).callId)
        service.nothing("toolResponse")
        assertFalse(session.sendToolResult("nobody", OK))
        assertTrue(session.sendToolResult("a", OK))
        assertFalse(session.sendToolResult("a", OK))
        val answers = service.next("toolResponse").getValue("functionResponses").jsonArray.map { it.jsonObject }
        assertEquals(listOf("a", "b"), answers.map { it.getValue("id").jsonPrimitive.content })
        assertTrue("unsupported_tool" in answers[1].toString())
        assertNull(events.tryReceive().getOrNull())
    }

    @Test fun `words to say start no work, the next question does`() = call {
        session.sendGreeting("Hello.")
        service.next("realtimeInput")
        fun ask(id: String) = line.frame("""{"toolCall":{"functionCalls":[{"id":"$id","name":"cancel_task","args":{"task_id":"1","words":"stop"}}]}}""")
        ask("a")
        assertTrue("not_a_request" in service.next("toolResponse").toString())
        send("""{"modelTurn":{"parts":[{"inlineData":{"data":"$SOUND"}}]},"turnComplete":true}""")
        expect(LiveVoiceEvent.AssistantAudioStarted)
        assertTrue(next() is LiveVoiceEvent.Audio)
        expect(LiveVoiceEvent.AssistantAudioEnded)
        ask("b")
        assertEquals("b", (next() as LiveVoiceEvent.FunctionCall).callId)
    }

    @Test fun `the result of a call that was taken back still reaches the model`() = call {
        line.frame("""{"toolCall":{"functionCalls":[{"id":"a","name":"cancel_task","args":{"task_id":"1","words":"stop"}}]}}""")
        next()
        line.frame("""{"toolCallCancellation":{"ids":["a"]}}""")
        line.frame("{}")
        Thread.sleep(100)
        assertTrue(session.sendToolResult("a", OK))
        assertTrue("cancel_task" in service.next("clientContent").toString())
    }

    @Test fun `a connection that has to end is replaced and the conversation goes on`() = call {
        service.next("setup")
        line.frame("""{"sessionResumptionUpdate":{"newHandle":"h1","resumable":true}}""")
        line.frame("""{"goAway":{"timeLeft":"50s"}}""")
        assertEquals("h1", service.next("setup").getValue("sessionResumption").jsonObject.getValue("handle").jsonPrimitive.content)
        val second = service.lines.poll(3, TimeUnit.SECONDS)!!
        assertTrue(session.sendPcm16(ByteArray(640)))
        second.frame("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"data":"$SOUND"}}]}}}""")
        expect(LiveVoiceEvent.AssistantAudioStarted)
    }

    @Test fun `a lost connection is picked up again, without a way back it ends the call`() = call {
        service.next("setup")
        line.frame("""{"sessionResumptionUpdate":{"newHandle":"h1","resumable":true}}""")
        line.close(1011, "internal")
        assertEquals("h1", service.next("setup").getValue("sessionResumption").jsonObject.getValue("handle").jsonPrimitive.content)
        service.lines.poll(3, TimeUnit.SECONDS)!!.close(1011, "You exceeded your current quota, please check your plan and billing details.")
        assertEquals(LiveVoiceException.Kind.RATE_LIMITED, (next() as LiveVoiceEvent.Failed).error.kind)
    }

    @Test fun `a refused connection says why`() = runBlocking {
        suspend fun kind(keyCheck: Int = 200, settings: (WebSocket) -> Unit): LiveVoiceException.Kind {
            var kind: LiveVoiceException.Kind? = null
            served(Service(settings).also { it.keyCheck = keyCheck }) { _, client ->
                try { client(GeminiLiveTiming()).connect(LiveVoiceCredentials("test-key"), CONFIG); fail("connected") } catch (e: LiveVoiceException) { kind = e.kind }
            }
            return kind!!
        }
        assertEquals(LiveVoiceException.Kind.AUTH, kind { it.close(1008, "API key not valid. Please pass a valid API key.") })
        assertEquals(LiveVoiceException.Kind.PROVIDER, kind { it.close(1008, "models/x is not found for API version v1beta") })
        assertEquals(LiveVoiceException.Kind.NETWORK, kind { it.close(1011, "The service is overloaded") })
        assertEquals(LiveVoiceException.Kind.AUTH, kind(keyCheck = 400) { it.cancel() })
        assertEquals(LiveVoiceException.Kind.NETWORK, kind { it.cancel() })
        assertEquals(LiveVoiceException.Kind.TIMEOUT, kind { })
    }

    private companion object {
        val CONFIG = LiveVoiceConfig("Be brief.", "Puck", "gemini-4-live", agentTools = true)
        val OK = buildJsonObject { put("status", "ok") }
        val SOUND: String = Base64.getEncoder().encodeToString(ByteArray(4))
        /** The real service sends its JSON as binary frames. */
        fun WebSocket.frame(text: String) { send(text.encodeUtf8()) }
    }
}
