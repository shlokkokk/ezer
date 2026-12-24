package com.shlok.ezer.calls
import com.shlok.ezer.voice.*

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import okhttp3.*
import okio.ByteString
import org.junit.Assert.*
import org.junit.Test

class RealtimeNoticeCorrelationTest {
    private class Socket : WebSocket {
        val sent = mutableListOf<JsonObject>()
        override fun request() = Request.Builder().url("http://localhost/").build()
        override fun queueSize() = 0L
        override fun send(text: String): Boolean { sent += Json.parseToJsonElement(text).jsonObject; return true }
        override fun send(bytes: ByteString) = true
        override fun close(code: Int, reason: String?) = true
        override fun cancel() {}
    }

    private class Connection(timeout: Long = 200) : AutoCloseable {
        val socket = Socket()
        val session = LiveVoiceSession(LiveVoiceConfig(), 1, timeout)
        init {
            session.attach(socket)
            session.listener.onOpen(socket, Response.Builder().request(socket.request())
                .protocol(Protocol.HTTP_1_1).code(101).message("test").build())
            emit("""{"type":"session.created"}""")
            emit("""{"type":"session.updated"}""")
        }
        fun emit(json: String) = session.listener.onMessage(socket, json)
        fun notice(done: (Boolean) -> Unit): String {
            assertTrue(session.sendNotice("report", done))
            val frame = socket.sent.last()
            return frame.getValue("response").jsonObject.getValue("metadata")
                .jsonObject.getValue("ezer_notice_id").jsonPrimitive.content
        }
        fun created(response: String, request: String) = emit("""{"type":"response.created","response":{
            "id":"$response","metadata":{"ezer_notice_id":"$request"}}}""")
        fun audio(type: String, response: String?) = emit(buildJsonObject {
            put("type", type)
            response?.let { put("response_id", it) }
        }.toString())
        fun done(response: String?, status: String = "completed") = emit(
            """{"type":"response.done","response":{"id":${response?.let { "\"$it\"" }},"status":"$status"}}""")
        /** The reply to [request], with its audio playing. */
        fun playing(response: String, request: String) {
            created(response, request)
            audio(LiveVoiceProtocol.AUDIO_STARTED, response)
        }
        override fun close() = session.listener.onClosed(socket, 1000, "test")
    }

    @Test fun unrelatedOrAnonymousAudioFallsBackWithoutClaimingSuccess() = runBlocking {
        Connection().use { c ->
            val ends = Channel<Boolean>(4)
            c.notice { ends.trySend(it) }
            c.audio(LiveVoiceProtocol.AUDIO_STARTED, "older")
            c.done("older")
            c.audio(LiveVoiceProtocol.AUDIO_STARTED, null)
            c.done(null)
            assertTrue(c.session.sendPcm16(ByteArray(640)))
            assertEquals(false, withTimeout(3000) { ends.receive() })
            c.close()
            assertFalse(ends.tryReceive().isSuccess)
        }
    }

    @Test fun onlyTheCorrelatedResponseCanCompleteANotice() {
        Connection(timeout = 3000).use { c ->
            val ends = mutableListOf<Boolean>()
            val request = c.notice { ends += it }
            c.audio(LiveVoiceProtocol.AUDIO_STARTED, "old")
            c.done("old")
            assertTrue(ends.isEmpty())
            c.playing("new", request)
            c.done("new")
            c.done("new")
            c.close()
            assertEquals(listOf(true), ends)
        }
    }

    private fun Connection.refuseLast(withId: Boolean = true) {
        val id = socket.sent.last().getValue("event_id")
        emit("""{"type":"error","error":{"type":"invalid_request_error","code":"conversation_already_has_active_response","message":"busy"${if (withId) ",\"event_id\":$id" else ""}}}""")
    }

    @Test fun aNoticeRefusedDuringAReplyIsSpokenAfterItAndTheCallGoesOn() {
        for (withId in listOf(true, false)) Connection(timeout = 3000).use { c ->
            val ends = mutableListOf<Boolean>()
            val request = c.notice { ends += it }
            val sent = c.socket.sent.size
            c.refuseLast(withId)
            assertEquals("nothing while the reply runs", sent, c.socket.sent.size)
            c.done("running")
            assertEquals(request, c.socket.sent.last().getValue("response").jsonObject.getValue("metadata")
                .jsonObject.getValue("ezer_notice_id").jsonPrimitive.content)
            assertEquals(sent + 1, c.socket.sent.size)
            c.playing("new", request)
            c.done("new")
            assertEquals(listOf(true), ends)
            assertEquals("asked once more, not for ever", sent + 1, c.socket.sent.size)
            assertTrue(c.session.sendPcm16(ByteArray(640)))
        }
    }

    @Test fun aRefusedNoticeThatWasGivenUpIsNotSpokenLater() {
        Connection(timeout = 3000).use { c ->
            val ends = mutableListOf<Boolean>()
            c.notice { ends += it }
            c.refuseLast()
            c.emit("""{"type":"input_audio_buffer.speech_started","item_id":"u1"}""")
            val sent = c.socket.sent.size
            c.done("running", "cancelled")
            assertEquals(listOf(false), ends)
            assertTrue(c.socket.sent.drop(sent).none { it.getValue("type").jsonPrimitive.content == "response.create" })
        }
    }

    @Test fun noticeCannotBeReboundToAnotherResponse() {
        Connection(timeout = 3000).use { c ->
            val ends = mutableListOf<Boolean>()
            val request = c.notice { ends += it }
            c.playing("bound", request)
            c.playing("other", request)
            c.done("other")
            assertEquals(listOf(false), ends)
            c.close()
            assertEquals(listOf(false), ends)
        }
    }

    @Test fun anonymousCompletionCannotConfirmACorrelatedNotice() {
        Connection(timeout = 3000).use { c ->
            val ends = mutableListOf<Boolean>()
            val request = c.notice { ends += it }
            c.playing("bound", request)
            c.done(null)
            assertTrue(ends.isEmpty())
            c.done("bound")
            assertEquals(listOf(true), ends)
        }
    }

    @Test fun playbackWithoutFurtherProgressAlsoFallsBack() = runBlocking {
        Connection().use { c ->
            val ends = Channel<Boolean>(4)
            val request = c.notice { ends.trySend(it) }
            c.playing("stalled", request)
            assertEquals(false, withTimeout(3000) { ends.receive() })
            c.close()
            assertFalse(ends.tryReceive().isSuccess)
        }
    }

    @Test fun openAiAudioDoneWaitsForTheResponseTerminalStatus() {
        for (status in listOf("completed", "cancelled", "failed", "incomplete")) {
            Connection(timeout = 3000).use { c ->
                val ends = mutableListOf<Boolean>()
                val request = c.notice { ends += it }
                c.created("response", request)
                c.audio(LiveVoiceProtocol.AUDIO_STARTED, "response")
                c.audio(LiveVoiceProtocol.AUDIO_DONE, "response")
                assertTrue(ends.isEmpty())
                c.done("response", status)
                c.close()
                assertEquals(listOf(status == "completed"), ends)
            }
        }
    }

    @Test fun anIdentifiedResponseThatNeverPlaysStillTimesOut() = runBlocking {
        Connection().use { c ->
            val ends = Channel<Boolean>(4)
            val request = c.notice { ends.trySend(it) }
            c.created("silent", request)
            assertEquals(false, withTimeout(3000) { ends.receive() })
            c.audio(LiveVoiceProtocol.AUDIO_STARTED, "silent")
            c.audio(LiveVoiceProtocol.AUDIO_DONE, "silent")
            c.done("silent", "completed")
            c.close()
            assertFalse(ends.tryReceive().isSuccess)
        }
    }

    @Test fun completedResponseWithoutAudioFallsBackImmediately() {
        Connection(timeout = 3000).use { c ->
            val ends = mutableListOf<Boolean>()
            val request = c.notice { ends += it }
            c.created("silent", request)
            c.done("silent", "completed")
            assertEquals(listOf(false), ends)
        }
    }

    @Test fun aNoticeCutByTheUserOrCancelledEndsUnspoken() {
        Connection(timeout = 3000).use { c ->
            val ends = mutableListOf<Boolean>()
            c.playing("r1", c.notice { ends += it })
            c.emit("""{"type":"input_audio_buffer.speech_started","item_id":"u1"}""")
            assertEquals(listOf(false), ends)
            c.playing("r2", c.notice { ends += it })
            c.done("r2", "cancelled")
            assertEquals(listOf(false, false), ends)
        }
    }

    @Test fun aNoticeStillPendingWhenTheCallEndsEndsUnspoken() {
        val ends = mutableListOf<Boolean>()
        Connection(timeout = 3000).use { c -> c.notice { ends += it } }
        assertEquals(listOf(false), ends)
    }

    @Test fun cueUsesTheSameMetadataAndCompletionRules() {
        Connection(timeout = 3000).use { c ->
            val ends = mutableListOf<Boolean>()
            assertTrue(c.session.sendCue("owner answered") { ends += it })
            val id = c.socket.sent.last().getValue("response").jsonObject.getValue("metadata")
                .jsonObject.getValue("ezer_notice_id").jsonPrimitive.content
            c.created("reply", id)
            c.audio(LiveVoiceProtocol.AUDIO_STARTED, "reply")
            c.done("reply", "completed")
            assertEquals(listOf(true), ends)
        }
    }
}
