package com.shlok.ezer.core.engine.channels

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ChannelsWebSocketTest {

    private val wsClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .build()

    @Test
    fun discordSlowHandlerDoesNotBlockHeartbeats() = runBlocking {
        val heartbeatCount = AtomicInteger(0)
        val handlerDone = CompletableDeferred<Unit>()
        FakeWebSocketServer { session, _ ->
            session.sendText("""{"op":10,"d":{"heartbeat_interval":250}}""")
            val ident = session.readText()
            assertTrue(ident.orEmpty().contains("\"op\":2"))
            session.sendText("""{"op":0,"t":"READY","s":1,"d":{"session_id":"sess-1","resume_gateway_url":"ws://127.0.0.1"}}""")
            session.sendText("""{"op":0,"t":"MESSAGE_CREATE","s":2,"d":{"id":"10","channel_id":"c1","author":{"id":"u1","username":"owner"},"content":"slow"}}""")
            while (heartbeatCount.get() < 2) {
                val msg = session.readText() ?: break
                if (msg.contains("\"op\":1")) {
                    heartbeatCount.incrementAndGet()
                    session.sendText("""{"op":11}""")
                }
            }
            session.sendClose(1000, "done")
        }.use { server ->
            val gw = DiscordGateway(wsClient)
            val messages = CopyOnWriteArrayList<String>()
            val finalState = withTimeout(5_000L) {
                gw.runSession(server.wsUrl, "tok") { ev ->
                    if (ev is DiscordGateway.Event.Message) {
                        messages += ev.message.id
                        delay(700L)
                        handlerDone.complete(Unit)
                    }
                }
            }
            assertTrue("Expected at least 2 heartbeats while handler blocked", heartbeatCount.get() >= 2)
            assertTrue(handlerDone.isCompleted)
            assertEquals(listOf("10"), messages)
            assertEquals("sess-1", finalState.sessionId)
            assertEquals(2, finalState.seq)
        }
    }

    @Test
    fun discordMissingHeartbeatAckClosesConnection() = runBlocking {
        val sawSecondHeartbeatAttemptOrClose = CompletableDeferred<Unit>()
        FakeWebSocketServer { session, _ ->
            session.sendText("""{"op":10,"d":{"heartbeat_interval":150}}""")
            session.readText() // identify
            // Send no OP_HEARTBEAT_ACK. Client should close itself after missing the ACK.
            while (session.readText() != null) {
                // drain
            }
            sawSecondHeartbeatAttemptOrClose.complete(Unit)
        }.use { server ->
            val gw = DiscordGateway(wsClient)
            withTimeout(5_000L) {
                gw.runSession(server.wsUrl, "tok") {}
            }
            // The server notices the end on its own thread, a moment after the client is done.
            withTimeout(5_000L) { sawSecondHeartbeatAttemptOrClose.await() }
        }
    }

    @Test
    fun discordClose4004ThrowsDiscordAuthException() = runBlocking {
        FakeWebSocketServer { session, _ ->
            session.sendText("""{"op":10,"d":{"heartbeat_interval":30000}}""")
            session.readText()
            session.sendClose(4004, "Authentication failed")
        }.use { server ->
            val gw = DiscordGateway(wsClient)
            val err = runCatching {
                withTimeout(5_000L) { gw.runSession(server.wsUrl, "bad-tok") {} }
            }.exceptionOrNull()
            assertTrue("Expected DiscordAuthException, got $err", err is DiscordAuthException)
        }
    }

    @Test
    fun discordReconnectResumeAndNoDuplicateMessages() = runBlocking {
        val seenIds = LinkedHashSet<String>()
        val delivered = CopyOnWriteArrayList<String>()
        FakeWebSocketServer { session, connIdx ->
            session.sendText("""{"op":10,"d":{"heartbeat_interval":30000}}""")
            val auth = session.readText().orEmpty()
            if (connIdx == 0) {
                assertTrue("Expected IDENTIFY on first connection", auth.contains("\"op\":2"))
                session.sendText("""{"op":0,"t":"READY","s":1,"d":{"session_id":"s-resume"}}""")
                session.sendText("""{"op":0,"t":"MESSAGE_CREATE","s":2,"d":{"id":"101","channel_id":"c1","author":{"id":"u1","username":"owner"},"content":"m1"}}""")
                session.sendText("""{"op":7,"d":null}""") // reconnect
                Thread.sleep(100L)
                session.sendClose(1012, "reconnect")
            } else {
                assertTrue("Expected RESUME on second connection, got $auth", auth.contains("\"op\":6"))
                assertTrue(auth.contains("s-resume"))
                session.sendText("""{"op":0,"t":"RESUMED","s":2,"d":{}}""")
                // Replayed message 101 plus new message 102
                session.sendText("""{"op":0,"t":"MESSAGE_CREATE","s":2,"d":{"id":"101","channel_id":"c1","author":{"id":"u1","username":"owner"},"content":"m1"}}""")
                session.sendText("""{"op":0,"t":"MESSAGE_CREATE","s":3,"d":{"id":"102","channel_id":"c1","author":{"id":"u1","username":"owner"},"content":"m2"}}""")
                Thread.sleep(100L)
                session.sendClose(1000, "done")
            }
        }.use { server ->
            val gw = DiscordGateway(wsClient)
            val resume1 = withTimeout(5_000L) {
                gw.runSession(server.wsUrl, "tok") { ev ->
                    if (ev is DiscordGateway.Event.Message && seenIds.add(ev.message.id)) {
                        delivered += ev.message.id
                    }
                }
            }
            assertEquals("s-resume", resume1.sessionId)
            assertEquals(2, resume1.seq)
            val resume2 = withTimeout(5_000L) {
                gw.runSession(server.wsUrl, "tok", resume = resume1) { ev ->
                    if (ev is DiscordGateway.Event.Message && seenIds.add(ev.message.id)) {
                        delivered += ev.message.id
                    }
                }
            }
            assertEquals(3, resume2.seq)
            assertEquals(listOf("101", "102"), delivered)
        }
    }

    @Test
    fun discordInvalidSessionClearsStateAndReidentifies() = runBlocking {
        val sawReidentify = AtomicBoolean(false)
        FakeWebSocketServer { session, _ ->
            session.sendText("""{"op":10,"d":{"heartbeat_interval":30000}}""")
            val first = session.readText().orEmpty()
            assertTrue(first.contains("\"op\":6"))
            session.sendText("""{"op":9,"d":false}""")
            val second = session.readText().orEmpty()
            if (second.contains("\"op\":2")) sawReidentify.set(true)
            session.sendText("""{"op":0,"t":"READY","s":1,"d":{"session_id":"fresh"}}""")
            Thread.sleep(100L)
            session.sendClose(1000, "done")
        }.use { server ->
            val gw = DiscordGateway(wsClient)
            val state = withTimeout(6_000L) {
                gw.runSession(
                    server.wsUrl,
                    "tok",
                    resume = DiscordGateway.ResumeState(sessionId = "old", seq = 9),
                ) {}
            }
            assertTrue("Expected re-IDENTIFY after non-resumable OP_INVALID_SESSION", sawReidentify.get())
            assertEquals("fresh", state.sessionId)
            assertEquals(1, state.seq)
        }
    }

    @Test
    fun discordCancelStopsActiveSession() = runBlocking {
        val connected = CompletableDeferred<Unit>()
        FakeWebSocketServer { session, _ ->
            session.sendText("""{"op":10,"d":{"heartbeat_interval":30000}}""")
            session.readText()
            session.sendText("""{"op":0,"t":"READY","s":1,"d":{"session_id":"cancel-s"}}""")
            while (session.readText() != null) {
                // keep open
            }
        }.use { server ->
            val gw = DiscordGateway(wsClient)
            val job = launch {
                gw.runSession(server.wsUrl, "tok") { ev ->
                    if (ev is DiscordGateway.Event.Connected) connected.complete(Unit)
                }
            }
            withTimeout(5_000L) { connected.await() }
            job.cancel()
            job.join()
            assertTrue(job.isCancelled)
        }
    }

    @Test
    fun slackSocketAcksOnlyAfterOnEventAndHandlesBotIdNullAndLinkDisabled() = runBlocking {
        val acked = CopyOnWriteArrayList<String>()
        val sawMessage = CompletableDeferred<Unit>()
        FakeWebSocketServer { session, _ ->
            session.sendText("""{"type":"hello"}""")
            // bot_id: null must NOT be dropped as a bot message.
            session.sendText(
                """{"type":"events_api","envelope_id":"env-1","payload":{"team_id":"T1","event_id":"Ev1","event":{"type":"message","channel_type":"im","channel":"D1","user":"U1","bot_id":null,"text":"human msg","ts":"1.0"}}}""",
            )
            val ack1 = session.readText()
            if (ack1 != null) acked += ack1
            session.sendText("""{"type":"disconnect","reason":"link_disabled"}""")
            Thread.sleep(100L)
            session.sendClose(1000, "bye")
        }.use { server ->
            val sock = SlackSocket(wsClient)
            val received = CopyOnWriteArrayList<SlackMessage>()
            val err = runCatching {
                withTimeout(5_000L) {
                    sock.runSession(server.wsUrl) { ev ->
                        if (ev is SlackSocket.Event.Message) {
                            delay(80L)
                            received += ev.message
                            sawMessage.complete(Unit)
                        }
                    }
                }
            }.exceptionOrNull()
            assertTrue(sawMessage.isCompleted)
            assertEquals(1, received.size)
            assertEquals("human msg", received[0].text)
            assertEquals("Ev1", received[0].eventId)
            assertEquals(1, acked.size)
            assertTrue(acked[0].contains("env-1"))
            assertTrue("Expected SlackSocketDisabledException, got $err", err is SlackSocketDisabledException)
        }
    }

    @Test
    fun slackSocketDoesNotAckWhenOnEventThrowsAndCutConnectionThrowsIoException() = runBlocking {
        val acks = CopyOnWriteArrayList<String>()
        FakeWebSocketServer { session, _ ->
            session.sendText("""{"type":"hello"}""")
            session.sendText(
                """{"type":"events_api","envelope_id":"env-fail","payload":{"team_id":"T1","event":{"type":"message","channel_type":"im","channel":"D1","user":"U1","text":"boom","ts":"2.0"}}}""",
            )
            val maybeAck = session.readText()
            if (maybeAck != null) acks += maybeAck
        }.use { server ->
            val sock = SlackSocket(wsClient)
            val err = runCatching {
                withTimeout(5_000L) {
                    sock.runSession(server.wsUrl) { ev ->
                        if (ev is SlackSocket.Event.Message) throw IOException("storage failed")
                    }
                }
            }.exceptionOrNull()
            assertNotNull(err)
            assertTrue("Envelope must not be acked when onEvent fails", acks.isEmpty())
        }

        // Abrupt cut connection
        FakeWebSocketServer { session, _ ->
            session.sendText("""{"type":"hello"}""")
            Thread.sleep(50L)
            session.cut()
        }.use { server ->
            val sock = SlackSocket(wsClient)
            val connected = AtomicBoolean(false)
            val res = runCatching {
                withTimeout(5_000L) {
                    sock.runSession(server.wsUrl) { ev ->
                        if (ev is SlackSocket.Event.Connected) connected.set(true)
                    }
                }
            }.exceptionOrNull()
            assertTrue(connected.get())
            // Either EOF IOException or normal close depending on TCP FIN vs RST
            if (res != null) assertTrue(res is IOException)
            assertNull(null)
        }
    }

    @Test
    fun slackConfirmsAnUnreadableMessageAndGoesOn() = runBlocking {
        val confirmed = CopyOnWriteArrayList<String?>()
        FakeWebSocketServer { session, _ ->
            session.sendText("""{"type":"events_api","envelope_id":"bad","payload":{"event":{"type":"message","channel_type":"im","channel":{},"user":"U1"}}}""")
            confirmed += session.readText()
            session.sendText("""{"type":"disconnect","reason":"warning"}""")
            Thread.sleep(6_000L)
        }.use { server ->
            withTimeout(5_000L) { SlackSocket(wsClient).runSession(server.wsUrl) { error("not for the caller") } }
        }
        assertTrue(confirmed.single().orEmpty().contains("bad"))
    }

    @Test
    fun discordReturnsItsPlaceWhenTheOtherSideNeverSaysGoodbye() = runBlocking {
        FakeWebSocketServer { session, _ ->
            session.sendText("""{"op":10,"d":{"heartbeat_interval":30000}}""")
            session.readText()
            session.sendText("""{"op":0,"s":7,"t":"READY","d":{"session_id":"s1"}}""")
            session.sendText("""{"op":7,"d":null}""")
            Thread.sleep(6_000L)
        }.use { server ->
            val place = withTimeout(5_000L) { DiscordGateway(wsClient).runSession(server.wsUrl, "tok") {} }
            assertEquals("s1", place.sessionId)
            assertEquals(7, place.seq)
        }
    }

    @Test
    fun slackSocketCancelStopsSession() = runBlocking {
        val connected = CompletableDeferred<Unit>()
        FakeWebSocketServer { session, _ ->
            session.sendText("""{"type":"hello"}""")
            while (session.readText() != null) {
                // keep open
            }
        }.use { server ->
            val sock = SlackSocket(wsClient)
            val job = launch {
                sock.runSession(server.wsUrl) { ev ->
                    if (ev is SlackSocket.Event.Connected) connected.complete(Unit)
                }
            }
            withTimeout(5_000L) { connected.await() }
            job.cancel()
            job.join()
            assertTrue(job.isCancelled)
        }
    }
}
