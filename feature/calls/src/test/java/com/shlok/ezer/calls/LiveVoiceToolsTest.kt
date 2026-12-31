package com.shlok.ezer.calls

import com.shlok.ezer.core.engine.assembly.DeskToolIndex
import com.shlok.ezer.core.engine.frontdesk.DeskPersona
import com.shlok.ezer.core.engine.frontdesk.DeskPrompt
import com.shlok.ezer.core.engine.frontdesk.DeskToolSet
import com.shlok.ezer.core.engine.frontdesk.DeskTools
import com.shlok.ezer.core.engine.prompt.PersonaPrompt
import com.shlok.ezer.voice.*
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tool registration, validation, pairing and at-most-once delivery, over a real local WebSocket. */
class LiveVoiceToolsTest {
    private val phone = LiveVoiceConfig(enablePhoneDtmf = true)
    private val agent = LiveVoiceConfig(agentTools = true)
    private val success = buildJsonObject { put("ok", true); put("sent", 1) }
    private val userTools = DeskTools.specs(DeskToolSet.User).map { it.getValue("name").jsonPrimitive.content }

    private fun digits(id: String, digits: String) =
        toolCall(id, "send_dtmf", buildJsonObject { put("digits", digits) }.toString())
    private fun configured(config: LiveVoiceConfig) =
        Json.parseToJsonElement(OpenAiCallProtocol.configure(config)).jsonObject.getValue("session").jsonObject
    private fun JsonObject.toolNames() =
        getValue("tools").jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content }
    private fun JsonObject.instructions() = getValue("instructions").jsonPrimitive.content
    private suspend fun Channel<LiveVoiceEvent>.next() = withTimeout(3_000) { receive() }
    private fun LiveVoiceFixture.collect(session: LiveVoiceSession) = Channel<LiveVoiceEvent>(32).also { events ->
        async { session.events.collect { events.send(it) } }
    }

    /** One tool output as call ID to result; fails on any other frame. */
    private suspend fun LiveVoiceFixture.nextResult(): Pair<String, JsonObject> {
        val frame = nextMessage()
        assertEquals("conversation.item.create", frame.type)
        val item = frame.getValue("item").jsonObject
        assertEquals("function_call_output", item.type)
        return item.getValue("call_id").jsonPrimitive.content to
            Json.parseToJsonElement(item.getValue("output").jsonPrimitive.content).jsonObject
    }

    private fun JsonObject.error() = getValue("error").jsonPrimitive.content

    private suspend fun assertFailedClosed(session: LiveVoiceSession) {
        withTimeout(3_000) { session.awaitClosed() }
        val events = withTimeout(3_000) { session.events.toList() }
        assertFalse(events.any { it is LiveVoiceEvent.FunctionCall })
        assertEquals(LiveVoiceException.Kind.PROTOCOL, (events.last() as LiveVoiceEvent.Failed).error.kind)
    }

    @Test fun deskToolsAreTheUserSetAndWordsGetAFullUtterance() {
        assertEquals(userTools.toSet(), LiveVoiceProtocol.deskToolNames)
        for (name in listOf(DeskTools.DISPATCH, DeskTools.ADD, DeskTools.ANSWER, DeskTools.CANCEL)) {
            assertTrue(LiveVoiceProtocol.maxArgumentCharsFor(name) >
                LiveVoiceProtocol.MAX_UTTERANCE_CHARS + 2 * LiveVoiceProtocol.MAX_FUNCTION_ARGUMENT_CHARS)
        }
        assertEquals(LiveVoiceProtocol.MAX_FUNCTION_ARGUMENT_CHARS, LiveVoiceProtocol.maxArgumentCharsFor("send_dtmf"))
    }

    @Test fun toolsAreOptInAndInstructionsStayUntouchedWithoutThem() {
        val plain = configured(LiveVoiceConfig(systemPrompt = "say accordingly."))
        assertEquals("say accordingly.", plain.instructions())
        assertFalse(plain.containsKey("tools"))

        val call = configured(phone)
        assertEquals(listOf("send_dtmf", DeskTools.ASK_OWNER), call.toolNames())
        val dtmf = call.getValue("tools").jsonArray.first().jsonObject
        assertEquals("function", dtmf.type)
        val schema = dtmf.getValue("parameters").jsonObject
        assertEquals(listOf(JsonPrimitive("digits")), schema.getValue("required").jsonArray)
        val digits = schema.getValue("properties").jsonObject.getValue("digits").jsonObject
        assertEquals("^[0-9*#]{1,32}$", digits.getValue("pattern").jsonPrimitive.content)

        assertEquals(userTools, configured(agent).toolNames())
        assertEquals(
            listOf("send_dtmf", DeskTools.ASK_OWNER) + userTools,
            configured(LiveVoiceConfig(enablePhoneDtmf = true, agentTools = true)).toolNames(),
        )
    }

    @Test fun agentInstructionsLeadWithTheDeskPromptAndPersona() {
        val desk = DeskPrompt.user(spoken = true, toolIndex = DeskToolIndex.text)
        assertEquals(desk, configured(agent).instructions())
        assertEquals("$desk\n\nsay accordingly.", configured(agent.copy(systemPrompt = "say accordingly.")).instructions())
        val persona = DeskPersona("Nova", PersonaPrompt.layer("gentle", "speak more gently.", assistant = "Nova")!!)
        assertEquals(
            DeskPrompt.user(spoken = true, persona = persona, toolIndex = DeskToolIndex.text) + "\n\ntask board",
            configured(agent.copy(systemPrompt = "task board", deskPersona = persona)).instructions(),
        )
    }

    @Test fun connectWaitsForTheConfigurationToBeAcknowledged() = runBlocking {
        liveVoiceFixture(ackSession = false, ackConfig = false) {
            val connecting = async { client.connect(credentials, phone) }
            val peer = peer()
            assertTrue(messages.tryReceive().isFailure)
            peer.send("""{"type":"session.created","session":{"id":"local"}}""")
            assertEquals("session.update", nextMessage().type)
            assertFalse(connecting.isCompleted)
            // event_id identifies this server event; it need not echo the request ID.
            peer.send("""{"type":"session.updated","event_id":"server-generated-update-event"}""")
            val session = withTimeout(3_000) { connecting.await() }
            assertTrue(session.sendGreeting("hello"))
            assertEquals("response.create", nextMessage().type)
            assertFalse(session.sendNotice(""))
            finish(session)
        }
    }

    @Test fun configurationTimeoutIsBoundedAndNeverRetries() = runBlocking {
        liveVoiceFixture(ackConfig = false, connectTimeoutMs = 500) {
            val failure = runCatching { client.connect(credentials, agent) }.exceptionOrNull()
            assertEquals(LiveVoiceException.Kind.TIMEOUT, (failure as LiveVoiceException).kind)
            assertEquals("session.update", nextMessage().type)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun aBatchExecutesOnceAndReturnsItsResultsTogether() = runBlocking {
        liveVoiceFixture {
            val session = connect(phone)
            val events = collect(session)
            val frame = toolResponse("r1", digits("one", "1"), digits("two", "02*#"))
            peer().send(frame)
            val first = events.next() as LiveVoiceEvent.FunctionCall
            val second = events.next() as LiveVoiceEvent.FunctionCall
            assertEquals("one" to "send_dtmf", first.callId to first.name)
            assertEquals("02*#", second.arguments.getValue("digits").jsonPrimitive.content)
            assertFalse(session.sendToolResult("unknown", success))
            // Results keep the order of the calls, so "two" finishing first must still wait for "one".
            assertTrue(session.sendToolResult(second.callId, success))
            assertTrue(session.sendToolResult(first.callId, success))
            assertEquals("one" to success, nextResult())
            assertEquals("two" to success, nextResult())
            assertEquals("response.create", nextMessage().type)
            assertFalse(session.sendToolResult(first.callId, success))

            peer().send(frame) // Neither a completed nor a pending replay presses keys again.
            peer().send(toolResponse("r2", digits("three", "3")))
            val third = events.next() as LiveVoiceEvent.FunctionCall
            assertEquals("three", third.callId)
            peer().send(toolResponse("r2", digits("three", "3")))
            peer().send("""{"type":"input_audio_buffer.committed"}""")
            assertEquals(LiveVoiceEvent.InputAudioCommitted, events.next())
            assertTrue(session.sendToolResult(third.callId, success))
            assertEquals("three", nextResult().first)
            finish(session)
            assertFalse(session.sendToolResult(third.callId, success))
        }
    }

    @Test fun malformedPhoneArgumentsReturnErrorsWithoutPhoneEvents() = runBlocking {
        liveVoiceFixture {
            val session = connect(phone)
            val events = collect(session)
            val cases = listOf(
                toolCall("empty", "send_dtmf", """{"digits":""}"""),
                toolCall("letters", "send_dtmf", """{"digits":"12a"}"""),
                toolCall("longdigits", "send_dtmf", """{"digits":"${"1".repeat(33)}"}"""),
                toolCall("extra", "send_dtmf", """{"digits":"1","number":"123"}"""),
                toolCall("json", "send_dtmf", "{"),
                toolCall("huge", "send_dtmf", "x".repeat(257)),
                toolCall("other", "dial_number", """{"digits":"1"}"""),
                buildJsonObject {
                    put("type", "function_call")
                    put("call_id", "notstring")
                    put("name", "send_dtmf")
                    put("arguments", buildJsonObject { put("digits", "1") })
                },
            )
            peer().send(toolResponse("r", *cases.toTypedArray()))
            repeat(cases.size) { assertTrue(nextResult().second.containsKey("error")) }
            assertEquals("response.create", nextMessage().type)
            peer().send("""{"type":"input_audio_buffer.committed"}""")
            assertEquals(LiveVoiceEvent.InputAudioCommitted, events.next())
            finish(session)
        }
    }

    @Test fun oversizedOrMalformedDeskArgumentsAreAnsweredWithErrors() = runBlocking {
        liveVoiceFixture {
            val session = connect(agent)
            val events = collect(session)
            val tooLong = "j".repeat(LiveVoiceProtocol.maxArgumentCharsFor(DeskTools.DISPATCH))
            val expected = listOf(
                toolCall("huge", DeskTools.DISPATCH, """{"words":"$tooLong","title":"x"}""") to "invalid_arguments",
                toolCall("empty", DeskTools.DISPATCH, """{"words":"","title":"x"}""") to "invalid_arguments",
                toolCall("missing", DeskTools.ANSWER, """{"words":"seven o'clock"}""") to "invalid_arguments",
                toolCall("extra", DeskTools.DISPATCH, """{"words":"set an alarm","title":"x","foo":"x"}""") to "invalid_arguments",
                toolCall("number", DeskTools.CANCEL, """{"task_id":1}""") to "invalid_arguments",
                toolCall("old", "ezer_request", """{"utterance":"set an alarm"}""") to "unsupported_tool",
                toolCall("dtmf", "send_dtmf", """{"digits":"1"}""") to "unsupported_tool",
                toolCall("other", "dial_number", """{"number":"123"}""") to "unsupported_tool",
            )
            peer().send(toolResponse("r", *expected.map { it.first }.toTypedArray()))
            for ((call, error) in expected) {
                val (id, result) = nextResult()
                assertEquals(call.getValue("call_id").jsonPrimitive.content, id)
                assertEquals(id, error, result.error())
            }
            assertFalse(events.tryReceive().isSuccess)
            finish(session)
        }
    }

    @Test fun fullLengthWordsArriveEvenWhenEscaped() = runBlocking {
        liveVoiceFixture {
            val session = connect(agent)
            val events = collect(session)
            val words = "w".repeat(LiveVoiceProtocol.MAX_UTTERANCE_CHARS)
            val title = "m".repeat(LiveVoiceProtocol.MAX_FUNCTION_ARGUMENT_CHARS)
            val note = "p".repeat(LiveVoiceProtocol.MAX_FUNCTION_ARGUMENT_CHARS)
            fun escaped(text: String) = text.map { "\\u%04x".format(it.code) }.joinToString("")
            val raw = """{"words":"${escaped(words)}","title":"${escaped(title)}","note":"${escaped(note)}"}"""
            peer().send(toolResponse("r", toolCall("full", DeskTools.DISPATCH, raw)))
            val call = events.next() as LiveVoiceEvent.FunctionCall
            assertEquals(words, call.arguments.getValue("words").jsonPrimitive.content)
            assertEquals(note, call.arguments.getValue("note").jsonPrimitive.content)
            finish(session)
        }
    }

    @Test fun phoneCallsOnlyLetAskOwnerThroughNotTheUserDeskTools() = runBlocking {
        liveVoiceFixture {
            val session = connect(phone)
            val events = collect(session)
            peer().send(toolResponse("r1", toolCall("ask", DeskTools.ASK_OWNER, """{"question":"can it move to Sunday?"}""")))
            val call = events.next() as LiveVoiceEvent.FunctionCall
            assertEquals(DeskTools.ASK_OWNER, call.name)
            assertEquals("can it move to Sunday?", call.arguments.getValue("question").jsonPrimitive.content)
            peer().send(toolResponse("r2", toolCall("dispatch", DeskTools.DISPATCH, """{"words":"book a table","title":"x"}""")))
            assertEquals("unsupported_tool", nextResult().second.error())
            assertFalse(events.tryReceive().isSuccess)
            finish(session)
        }
    }

    @Test fun explicitlyRetiredResponseCannotSendKeys() = runBlocking {
        liveVoiceFixture {
            val session = connect(phone)
            val events = collect(session)
            peer().send("""{"type":"response.output_audio_transcript.delta","response_id":"old","delta":"waiting for the menu"}""")
            peer().send("""{"type":"input_audio_buffer.speech_started","item_id":"menu"}""")
            peer().send(toolResponse("old", digits("stale", "1")))
            assertEquals("stale_response", nextResult().second.error())
            assertTrue(events.next() is LiveVoiceEvent.AssistantTranscript)
            assertEquals(LiveVoiceEvent.UserSpeaking, events.next())
            peer().send(toolResponse("new", digits("current", "2")))
            assertEquals("current", (events.next() as LiveVoiceEvent.FunctionCall).callId)
            assertTrue(session.sendToolResult("current", success))
            assertEquals("current", nextResult().first)
            finish(session)
        }
    }

    @Test fun queuedCallRetiredBeforeCollectionCannotExecute() = runBlocking {
        liveVoiceFixture {
            val session = connect(phone)
            peer().send(toolResponse("old", digits("queued", "1")))
            peer().send("""{"type":"input_audio_buffer.speech_started","item_id":"menu"}""")
            // This automatic rejection is a protocol barrier: earlier frames were processed,
            // while the valid call remains buffered with no consumer yet.
            peer().send(toolResponse("barrier", toolCall("barrier", "unknown", "{}")))
            assertEquals("unsupported_tool", nextResult().second.error())
            assertEquals("response.create", nextMessage().type)
            val events = collect(session)
            assertEquals(LiveVoiceEvent.UserSpeaking, events.next())
            val (id, result) = nextResult()
            assertEquals("queued", id)
            assertEquals("stale_response", result.error())
            // Anonymous calls have no response identity from which to infer retirement.
            peer().send(toolResponse(null, digits("anonymous", "2")))
            assertEquals("anonymous", (events.next() as LiveVoiceEvent.FunctionCall).callId)
            finish(session)
        }
    }

    @Test fun disabledToolsAndUnpairableOrOversizedBatchesFailClosed() = runBlocking {
        val unpairable = buildJsonObject {
            put("type", "function_call")
            put("name", "send_dtmf")
            put("arguments", """{"digits":"1"}""")
        }
        listOf(
            LiveVoiceConfig() to toolResponse("r", digits("disabled", "1")),
            phone to toolResponse("r", unpairable),
            phone to toolResponse("r", *Array(9) { digits("too-many-$it", "1") }),
            phone to toolResponse("r", digits("ambiguous", "1"), digits("ambiguous", "2")),
        ).forEach { (config, frame) ->
            liveVoiceFixture {
                val session = connect(config)
                peer().send(frame)
                assertFailedClosed(session)
            }
        }
    }

    @Test fun dedupeMemoryHasHardCapRatherThanEvictingExecutedIds() = runBlocking {
        liveVoiceFixture {
            val session = connect(phone)
            // Unsupported tools still consume IDs; the bound covers all successful and rejected deliveries.
            repeat(16) { batch ->
                peer().send(toolResponse("r$batch", *Array(8) { toolCall("id-${batch * 8 + it}", "unknown", "{}") }))
                repeat(8) { nextResult() }
                assertEquals("response.create", nextMessage().type)
            }
            peer().send(toolResponse("replay", digits("id-0", "1")))
            peer().send(toolResponse("over", digits("over-limit", "1")))
            assertFailedClosed(session)
        }
    }
}
