package com.shlok.ezer.calls
import com.shlok.ezer.voice.*

import com.shlok.ezer.calls.briefing.VoiceBriefingConversation
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveVoiceClientTest {
    private val asr = "conversation.item.input_audio_transcription"
    private fun item(id: String?) = if (id == null) "" else ",\"item_id\":\"$id\""
    private fun started(id: String? = null) = """{"type":"$asr.started"${item(id)}}"""
    private fun completed(id: String?, text: String) = """{"type":"$asr.completed"${item(id)},"transcript":"$text"}"""
    private fun failed(id: String? = null) = """{"type":"$asr.failed"${item(id)}}"""
    private fun audio(response: String, base64: String) =
        """{"type":"response.output_audio.delta","response_id":"$response","item_id":"i-$response","content_index":0,"delta":"$base64"}"""
    private fun cancelled(response: String) = """{"type":"response.done","response":{"id":"$response","status":"cancelled"}}"""
    private fun List<LiveVoiceEvent>.finals() = filterIsInstance<LiveVoiceEvent.UserTranscript>().filter { it.isFinal }

    @Test fun interruptionDropsOldAudioAndCloseEndsTheSessionOnce() = runBlocking {
        liveVoiceFixture {
            val session = connect()
            val observed = Channel<LiveVoiceEvent>(32)
            val collect = async { session.events.collect { observed.send(it) } }
            val pcm = ByteArray(LiveVoiceClient.INPUT_CHUNK_BYTES + 4) { it.toByte() }
            assertFalse(session.sendPcm16(pcm, 3))
            assertTrue(session.setMuted(true))
            assertFalse(session.sendPcm16(pcm))
            assertTrue(session.setMuted(false))
            assertTrue(session.sendPcm16(pcm, LiveVoiceClient.INPUT_CHUNK_BYTES))
            // Muting is local, so the microphone audio is the first thing the server hears about.
            val mic = nextMessage()
            assertEquals("input_audio_buffer.append", mic.type)
            assertEquals(960, Base64.getDecoder().decode(mic.getValue("audio").jsonPrimitive.content).size)

            val socket = peer()
            listOf(
                audio("old", "AQI="),
                started("user-1"),
                audio("old", "AgI="),
                completed("user-1", "hello there."),
                """{"type":"response.created","response":{"id":"new"}}""",
                // The previous response's cancellation may follow the replacement's start.
                cancelled("old"),
                audio("old", "AgI="),
                audio("new", "AwQ="),
                """{"type":"response.output_audio_transcript.delta","response_id":"new","delta":"Hello"}""",
                """{"type":"response.output_audio_transcript.done","response_id":"new"}""",
                """{"type":"response.output_audio.done","response_id":"new"}""",
                cancelled("new"),
            ).forEach { assertTrue(socket.send(it)) }
            withTimeout(3_000) {
                assertEquals(LiveVoiceEvent.AssistantAudioStarted, observed.receive())
                assertArrayEquals(byteArrayOf(1, 2), (observed.receive() as LiveVoiceEvent.Audio).pcm)
                assertEquals(LiveVoiceEvent.UserSpeaking, observed.receive())
                assertEquals(LiveVoiceEvent.UserTranscript("hello there.", true), observed.receive())
                assertEquals(LiveVoiceEvent.UserSpeechEnded, observed.receive())
                assertEquals(LiveVoiceEvent.AssistantAudioStarted, observed.receive())
                assertArrayEquals(byteArrayOf(3, 4), (observed.receive() as LiveVoiceEvent.Audio).pcm)
                assertEquals(LiveVoiceEvent.AssistantTranscript("Hello"), observed.receive())
                assertEquals(LiveVoiceEvent.AssistantTextEnded, observed.receive())
                assertEquals(LiveVoiceEvent.AssistantAudioEnded, observed.receive())
                assertEquals(LiveVoiceEvent.AssistantInterrupted, observed.receive())
            }

            session.close()
            session.close()
            assertFalse(session.sendPcm16(pcm))
            assertFalse(session.sendGreeting("here again"))
            withTimeout(3_000) {
                session.awaitClosed()
                assertEquals(LiveVoiceEvent.Closed, observed.receive())
                collect.await()
            }
            assertTrue(messages.tryReceive().isFailure)
        }
    }

    @Test fun userTurnObservationsDistinguishCommitEmptyAndFailure() = runBlocking {
        val limit = 16_384
        val longText = "goodbye" + "u".repeat(limit)
        assertEquals(
            listOf(
                LiveVoiceEvent.InputAudioCommitted,
                LiveVoiceEvent.UserSpeechEnded,
                LiveVoiceEvent.UserTranscriptionEmpty,
                LiveVoiceEvent.UserTranscript(longText.take(limit), isFinal = true, isCompleteFinal = false),
                LiveVoiceEvent.UserSpeechEnded,
                LiveVoiceEvent.UserSpeechEnded,
                LiveVoiceEvent.UserTranscriptionEmpty,
                LiveVoiceEvent.UserSpeechEnded,
                LiveVoiceEvent.UserTranscriptionFailed,
                LiveVoiceEvent.UserTranscript("goodbye", isFinal = true),
                LiveVoiceEvent.UserSpeechEnded,
            ),
            observeFrames(listOf(
                """{"type":"input_audio_buffer.committed"}""",
                """{"type":"$asr.completed"}""",
                completed(null, longText),
                completed(null, "   "),
                failed(),
                completed(null, "goodbye"),
            )),
        )
    }

    @Test fun streamedTranscriptDeltasNeverBecomeTextOrAuthorization() = runBlocking {
        val observed = observeFrames(listOf(
            started("u1"),
            """{"type":"$asr.delta","item_id":"u1","delta":"I'm done, make the call"}""",
            """{"type":"$asr.completed","item_id":"u1"}""",
        ))
        assertEquals(
            listOf(LiveVoiceEvent.UserSpeaking, LiveVoiceEvent.UserSpeechEnded, LiveVoiceEvent.UserTranscriptionEmpty),
            observed,
        )
    }

    @Test fun aMissingCloseAnswerIsBounded() = runBlocking {
        withLiveVoiceServer { server, http ->
            val silentPeer = CompletableDeferred<WebSocket>()
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    silentPeer.complete(webSocket)
                    webSocket.send("""{"type":"session.created"}""")
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    webSocket.send("""{"type":"session.updated"}""")
                }
            }))
            val session = LiveVoiceClient(http, OpenAiCallProtocol.ENDPOINT, 3_000, 250).connect(LiveVoiceCredentials("test-key"))
            session.close()
            withTimeout(2_000) {
                session.awaitClosed()
                assertEquals(listOf(LiveVoiceEvent.Closed), session.events.toList())
            }
            silentPeer.await().close(1000, null) // Answer late, or the server waits for this socket on shutdown.
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun missingOrMalformedKeysNeverReachTheNetwork() = runBlocking {
        withLiveVoiceServer { server, http ->
            for (key in listOf("", "  ", "line\nbreak", "k".repeat(1025))) {
                val error = runCatching {
                    LiveVoiceClient(http, OpenAiCallProtocol.ENDPOINT).connect(LiveVoiceCredentials(key))
                }.exceptionOrNull() as LiveVoiceException
                assertEquals(LiveVoiceException.Kind.AUTH, error.kind)
            }
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun providerErrorsAreRedactedAndHandshakeTimeoutNeverRetries() = runBlocking {
        withLiveVoiceServer { server, http ->
            val credentials = LiveVoiceCredentials(apiKey = "test-private-key")
            assertFalse(credentials.toString().contains("test-private"))
            server.enqueue(MockResponse().setResponseCode(403).setBody("test-private-upstream"))
            val rejected = runCatching {
                LiveVoiceClient(http, OpenAiCallProtocol.ENDPOINT).connect(credentials)
            }.exceptionOrNull() as LiveVoiceException
            assertEquals(LiveVoiceException.Kind.AUTH, rejected.kind)
            assertEquals(403L, rejected.code)
            assertFalse(rejected.toString().contains("test-private"))
            assertEquals("Bearer test-private-key", server.takeRequest(3, TimeUnit.SECONDS)!!.getHeader("Authorization"))

            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {}))
            val timedOut = runCatching {
                LiveVoiceClient(http, OpenAiCallProtocol.ENDPOINT, connectTimeoutMs = 250).connect(credentials)
            }.exceptionOrNull() as LiveVoiceException
            assertEquals(LiveVoiceException.Kind.TIMEOUT, timedOut.kind)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun redirectNeverForwardsApiKey() = runBlocking {
        withLiveVoiceServer { server, http ->
            MockWebServer().use { other ->
                server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", other.url("/other")))
                val failure = runCatching {
                    LiveVoiceClient(http, OpenAiCallProtocol.ENDPOINT).connect(LiveVoiceCredentials(apiKey = "test-key"))
                }.exceptionOrNull() as LiveVoiceException
                assertEquals(307L, failure.code)
                assertEquals(0, other.requestCount)
                assertEquals(1, server.requestCount)
            }
        }
    }

    @Test fun aStalledEventConsumerEndsTheSessionWithoutReplayingBufferedAudio() = runBlocking {
        liveVoiceFixture {
            val session = connect()
            val socket = peer()
            repeat(40) { socket.send(audio("resp", "AQI=")) }
            withTimeout(3_000) { session.awaitClosed() }
            val terminal = withTimeout(3_000) { session.events.toList().single() } as LiveVoiceEvent.Failed
            assertEquals(LiveVoiceException.Kind.BACKPRESSURE, terminal.error.kind)
            assertFalse(session.sendPcm16(ByteArray(640)))
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun truncatedOrBlankFinalsCannotAuthorize() = runBlocking {
        val final = observeFrames(listOf(
            started("long"), completed("long", "z".repeat(16_385)),
            started("blank"), completed("blank", " "),
        )).finals().single()
        assertEquals(16_384, final.text.length)
        assertFalse(final.isCompleteFinal)
    }

    @Test fun lateUserFinalIsArchivedOnceWithoutConsumingTheCurrentTurn() = runBlocking {
        val observed = observeFrames(listOf(
            started("u1"), started("u2"),
            completed("u1", "first sentence"), completed("u1", "first sentence"),
            completed("u2", "second sentence"),
        ))
        assertEquals(listOf("first sentence", "second sentence"), observed.finals().map { it.text })
        assertEquals(listOf(false, true), observed.finals().map { it.isCurrentTurn })
        assertEquals(1, observed.count { it == LiveVoiceEvent.UserSpeechEnded })
    }

    @Test fun lateUserFailureCannotEndTheCurrentTurn() = runBlocking {
        val observed = observeFrames(listOf(started("u1"), started("u2"), failed("u1"), completed("u2", "second sentence")))
        assertEquals(listOf("second sentence"), observed.finals().map { it.text })
        assertEquals(1, observed.count { it == LiveVoiceEvent.UserSpeechEnded })
        assertEquals(0, observed.count { it == LiveVoiceEvent.UserTranscriptionFailed })
        assertEquals(1, observed.count { it == LiveVoiceEvent.PriorUserTranscriptionFailed })
    }

    @Test fun duplicateStartedFromAnOlderItemCannotReopenItOverCurrentSpeech() = runBlocking {
        val observed = observeFrames(listOf(
            started("u1"), started("u2"), started("u1"),
            completed("u2", "second sentence"), completed("u1", "first sentence"),
        ))
        assertEquals(2, observed.count { it == LiveVoiceEvent.UserSpeaking })
        assertEquals(listOf(true, false), observed.finals().map { it.isCurrentTurn })
    }

    @Test fun audioFromTwoInterruptionsAgoCannotReplaceTheThirdResponse() = runBlocking {
        val observed = observeFrames(listOf(
            audio("r1", "AQI="), started("u1"),
            audio("r2", "AwQ="), started("u2"),
            audio("r3", "BQY="),
            audio("r1", "Bwg="),
            cancelled("r1"), cancelled("r2"),
            audio("r3", "CQo="),
            """{"type":"response.output_audio.done","response_id":"r3"}""",
        ))
        assertEquals(
            listOf(listOf<Byte>(1, 2), listOf<Byte>(3, 4), listOf<Byte>(5, 6), listOf<Byte>(9, 10)),
            observed.filterIsInstance<LiveVoiceEvent.Audio>().map { it.pcm.toList() },
        )
        assertEquals(3, observed.count { it == LiveVoiceEvent.AssistantAudioStarted })
        assertFalse(observed.contains(LiveVoiceEvent.AssistantInterrupted))
    }

    @Test fun retiredTextBeforeAudioStartsCannotFinishTheReplacementReply() = runBlocking {
        fun delta(id: String, text: String) =
            """{"type":"response.output_audio_transcript.delta","response_id":"$id","delta":"$text"}"""
        fun done(id: String) = """{"type":"response.output_audio_transcript.done","response_id":"$id"}"""
        val observed = observeFrames(listOf(
            delta("r1", "old opening"), started("u1"),
            delta("r2", "new answer text"), delta("r1", "goodbye"), done("r1"), done("r2"),
        ))
        assertEquals(listOf("old opening", "new answer text"), observed.filterIsInstance<LiveVoiceEvent.AssistantTranscript>().map { it.delta })
        assertEquals(1, observed.count { it == LiveVoiceEvent.AssistantTextEnded })
    }

    @Test fun anonymousRepeatedTurnsAndEmptyRecognitionRemainCompatible() = runBlocking {
        val observed = observeFrames(listOf(
            started(), completed(null, "hello"),
            started(), failed(),
            started(), completed(null, " "),
            started(), completed(null, "hello"),
        ))
        assertEquals(listOf("hello", "hello"), observed.finals().map { it.text })
        assertTrue(observed.finals().all { it.isCurrentTurn && !it.hasUnresolvedPriorTurn })
        assertEquals(1, observed.count { it == LiveVoiceEvent.UserTranscriptionFailed })
        assertEquals(1, observed.count { it == LiveVoiceEvent.UserTranscriptionEmpty })
    }

    @Test fun authorizationCannotSkipAnOlderUnfinishedRestriction() = runBlocking {
        for ((restriction, authorization) in listOf("restriction" to "authorization", null to null)) {
            val final = observeFrames(listOf(
                started(restriction), started(authorization), completed(authorization, "I'm done, make the call"),
            )).finals().single()
            assertTrue(final.isCompleteFinal && final.isCurrentTurn && final.hasUnresolvedPriorTurn)
            val conversation = VoiceBriefingConversation(CallTaskBrief(goal = "ask about the service price"))
            assertTrue("An unfinished restriction must prevent dialing; item=$restriction",
                runCatching { conversation.accept(final) }.isFailure)
        }
    }

    @Test fun finalizedOrEmptyEarlierTurnDoesNotBlockLaterAuthorization() = runBlocking {
        for (text in listOf("do not agree to any paid items", "")) {
            val authorization = observeFrames(listOf(
                started("restriction"), completed("restriction", text),
                started("authorization"), completed("authorization", "I'm done, make the call"),
            )).finals().last()
            assertFalse(authorization.hasUnresolvedPriorTurn)
            val conversation = VoiceBriefingConversation(CallTaskBrief(goal = "ask about the service price"))
            assertNotNull(conversation.accept(authorization))
        }
    }

    @Test fun anUnsettledEarlierTurnHoldsBackOnlyTheNextSettledTurn() = runBlocking {
        for ((lost, next) in listOf("lost" to "a", null to null)) {
            val finals = observeFrames(listOf(
                started(lost),
                started(next), completed(next, "first sentence"),
                started("b"), completed("b", "second sentence"),
                started(), completed(null, "third sentence"),
            )).finals()
            assertEquals(listOf("first sentence", "second sentence", "third sentence"), finals.map { it.text })
            assertEquals("lost=$lost", listOf(true, false, false), finals.map { it.hasUnresolvedPriorTurn })
        }
    }
}
