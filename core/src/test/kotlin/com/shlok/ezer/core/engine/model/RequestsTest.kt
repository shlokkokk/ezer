package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.BearerToken
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.OpenAiServiceTier
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.PromptCaching
import com.shlok.ezer.core.model.ToolSpec
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestsTest {
    private fun refusal(message: String, more: String = "") = json("""{"error":{"message":${quoted(message)}$more}}""", 400)

    @Test fun `7_20 the end of a base address is not doubled`() {
        val wanted = mapOf(Service.Chat to "/v1/chat/completions", Service.Anthropic to "/v1/messages", Service.Gemini to "/v1beta/models/m:generateContent", Service.Responses to "/v1/responses")
        for ((service, path) in wanted) for (end in listOf(service.base, service.base + "/", service.base + "//")) with(service) {
            answers(json(service.whole("x")))
            val model = service.model(server.url("/").toString().trimEnd('/') + end, options)
            runBlocking { model.complete("", hello, emptyList()) }
            assertEquals(path, request().path)
        }
    }

    @Test fun `an address that is none is an error and no crash`() = everyService {
        val seen = runCatching { runBlocking { service.model("not an address", options).complete("", hello, emptyList()) } }.exceptionOrNull()
        assertTrue(seen is ModelError.BadResponse)
    }

    /** Each optional field refused once: one more request, and the field is gone from then on. */
    private fun forgotten(service: Service, field: String, message: String, again: Int = 1, lasting: Boolean = true) = with(service) {
        answers(refusal(message), events(service.said("ok")), events(service.said("ok")))
        val seen = ArrayList<String>()
        runBlocking { withContext(OneToolCall) { repeat(2) { model.completeStreaming("SYS", hello, listOf(tap)) { seen += it } } } }
        val bodies = List(3) { body() }
        assertTrue(field in bodies[0])
        assertFalse(field in bodies[1])
        assertEquals(!lasting, field in bodies[2])
        assertEquals(bodies[0].keys - field, bodies[1].keys)
        assertEquals(2 + again, server.requestCount)
    }

    @Test fun `7_21 7_22 7_23 a refused field is left out for good`() {
        forgotten(Service.Chat, "max_tokens", "Unsupported parameter: 'max_tokens'")
        forgotten(Service.Chat, "stream_options", "Unknown field stream_options")
        forgotten(Service.Chat, "parallel_tool_calls", "parallel_tool_calls is not supported")
        forgotten(Service.Responses, "parallel_tool_calls", "parallel_tool_calls is not supported")
        forgotten(Service.Responses, "include", "reasoning.encrypted_content is not supported")
        forgotten(Service.Responses, "include", "Unknown parameter: 'include'")
        forgotten(Service.Anthropic, "tool_choice", "tool_choice: extra inputs are not permitted")
    }

    @Test fun `the same words with nothing to leave out end at once`() = with(Service.Chat, Options(caps = testCaps.copy(maxOutputTokens = null))) {
        answers(refusal("max_tokens is wrong"))
        assertTrue(fails(stream = false) is ModelError.Server)
        assertEquals(1, server.requestCount)
    }

    @Test fun `7_22 a service without streams gives a whole reply, shown once`() = with(Service.Chat) {
        answers(refusal("Streaming is not supported for this model"), json(service.whole("all")))
        assertEquals("all", ask().text)
        assertEquals(listOf("all"), shown)
        assertEquals("true", body()["stream"].toString())
        val second = body()
        assertEquals("false", second["stream"].toString())
        assertFalse("stream_options" in second)
    }

    @Test fun `9_2_8 9_2_9 other refusals cost no second request and no field`() = with(Service.Chat) {
        answers(refusal("upstream rejected the invalid request"), refusal("This model's maximum context length is 5 tokens. Reduce max_tokens."), json(service.whole("x")))
        assertTrue(fails() is ModelError.Server)
        assertTrue(fails() is ModelError.ContextTooLong)
        ask(stream = false)
        server.takeRequest(); server.takeRequest()
        assertTrue("max_tokens" in body())
    }

    private val everyThought = mapOf(
        Service.Chat to { at: String -> Part.Thinking("SECRET", ThoughtPlace("$at/chat/completions", "reasoning_content").write()) to "SECRET" },
        Service.Anthropic to { at: String -> Part.Thinking("SECRET", SignedThought.signature("$at/messages", "SIG")) to "SIG" },
        Service.Responses to { _: String -> Part.ToolCall("c", "tap", "{}", """[{"type":"reasoning","encrypted_content":"ENC"}]""") to "ENC" },
        Service.Gemini to { _: String -> Part.ToolCall("c", "tap", "{}", "GSIG") to "GSIG" },
    )

    @Test fun `7_24 8_10 9_2_7 private data goes back only to where it came from`() = everyService {
        val here = server.url("/v1").toString()
        for ((from, make) in everyThought) for (at in listOf(here, "https://other.example/v1")) {
            val (part, mark) = make(at)
            answers(json(service.whole("x")))
            ask(hello + ai(part, Part.ToolCall("d", "tap", "{}")) + results(Part.ToolResult("d", "r", false)), stream = false)
            val sent = request().body.readUtf8()
            val own = from == service && (at == here || from == Service.Gemini || from == Service.Responses)
            assertEquals("$from at $at", own, mark in sent)
            assertEquals("$from at $at", own && from in setOf(Service.Chat, Service.Anthropic), "SECRET" in sent)
            assertFalse("opaque" in sent)
        }
    }

    @Test fun `7_25 thoughts go back only with tools, in their own field`() = with(Service.Chat) {
        for (via in listOf("reasoning_content", "reasoning")) for (tools in listOf(listOf(tap), emptyList())) {
            answers(json(service.whole("x")))
            ask(hello + ai(Part.Thinking("T", ThoughtPlace(server.url("/v1/chat/completions").toString(), via).write()), text("a")), tools, stream = false)
            assertEquals(if (tools.isEmpty()) null else "\"T\"", body().objects("messages").last()[via]?.toString())
        }
    }

    @Test fun `7_26 thoughts of another conversation are dropped for good, once`() = with(Service.Anthropic) {
        val old = hello + ai(Part.Thinking("T", SignedThought.signature(server.url("/v1/messages").toString(), "SIG")), text("a")) + user(text("b"))
        answers(refusal("The signature is bound to a different conversation"), json(service.whole("x")), json(service.whole("x")), refusal("The signature is bound to a different conversation"))
        repeat(2) { ask(old, stream = false) }
        assertEquals(listOf(true, false, false), List(3) { "SIG" in request().body.readUtf8() })
        assertTrue(fails(old, stream = false) is ModelError.Server)
        assertEquals(4, server.requestCount)
    }

    @Test fun `7_27 a changing tail leaves everything before it as it is`() {
        for (service in listOf(Service.Chat, Service.Anthropic)) with(service, Options(caps = testCaps.copy(promptCaching = PromptCaching.Explicit))) {
            val base = listOf(user(text("one")), ai(text("two")), user(text("three")))
            for (messages in listOf(base, base + user(text("tail"), uncached = true), base + ai(text("x"), text("y")) + user(text("other tail"), uncached = true))) {
                answers(json(service.whole("x")))
                ask(messages, stream = false)
            }
            val sent = List(3) { body().objects("messages") }
            val stable = if (service == Service.Chat) 4 else 2
            assertEquals(sent[0].take(stable), sent[1].take(stable))
            assertEquals(sent[0].take(stable), sent[2].take(stable))
            for (one in sent) assertEquals(1, Regex("cache_control").findAll(one.last { "three" in it.toString() }.toString()).count())
            for (one in sent.drop(1)) assertFalse(Regex("tail\"[^{]*cache_control").containsMatchIn(one.toString()))
        }
    }

    @Test fun `7_28 an interrupted reply and what follows are plain texts`() = everyService {
        answers(json(service.whole("x")))
        ask(hello + ai(text("half a rep")) + user(text("stop, do this")), stream = false)
        val sent = request().body.readUtf8()
        assertTrue(sent.indexOf("half a rep") in 1 until sent.indexOf("stop, do this"))
    }

    @Test fun `7_29 Gemini gets only words it knows`() = with(Service.Gemini) {
        val schema = """{"type":"object","additionalProperties":false,"properties":{"const":{"type":"string","pattern":"x"},"free":{"type":"object","additionalProperties":true},
            "n":{"type":["null","integer"]},"k":{"const":"v"},"e":{"enum":[1,"a",null]},"nums":{"type":"integer","enum":[1,2]},"l":{"type":"array"},"i":{"items":[{"type":"number"}]},
            "u":{"oneOf":[{"type":"null"},{"type":"string","maxLength":3}]},"m":{"anyOf":[{"type":"string"},{"type":"number"}]},"r":{"${'$'}ref":"#/x"},"t":{"type":"string","required":["a"],"properties":{}}},
            "required":["const","gone"]}"""
        answers(json(service.whole("x")))
        ask(tools = listOf(ToolSpec("t", "d", schema), back), stream = false)
        val declared = body().objects("tools")[0].objects("functionDeclarations")
        assertNull(declared[1]["parameters"])
        val wanted = """{"type":"object","properties":{"const":{"pattern":"x","type":"string"},"free":{"type":"object"},"n":{"type":"integer","nullable":true},"k":{"enum":["v"],"type":"string"},
            "e":{"enum":["a"]},"nums":{"type":"integer"},"l":{"type":"array","items":{"type":"string"}},"i":{"type":"array","items":{"type":"number"}},"u":{"nullable":true,"type":"string","maxLength":3},
            "m":{"anyOf":[{"type":"string"},{"type":"number"}]},"r":{"type":"string"},"t":{"type":"string"}},"required":["const"]}"""
        assertEquals(Json.parseToJsonElement(wanted), declared[0]["parameters"])
    }

    @Test fun `7_30 only the first unsigned Gemini call gets the skip word`() = with(Service.Gemini) {
        answers(json(service.whole("x")))
        ask(hello + ai(Part.ToolCall("a", "tap", "{}"), Part.ToolCall("b", "tap", "{}")) + results(Part.ToolResult("a", "1", false), Part.ToolResult("b", "2", true)), stream = false)
        val parts = body().objects("contents").map { it.objects("parts") }
        assertEquals(listOf("\"skip_thought_signature_validator\"", null), parts[1].map { it["thoughtSignature"]?.toString() })
        assertEquals("""[{"name":"tap","response":{"content":"1"}}, {"name":"tap","response":{"content":"2","is_error":true}}]""", parts[2].map { it["functionResponse"] }.toString())
    }

    @Test fun `7_31 a refused speed is not sent again at another price`() = with(Service.Responses, Options(tier = OpenAiServiceTier.Fast)) {
        answers(refusal("Not for you", ""","param":"service_tier""""))
        assertTrue(fails() is ModelError.ServiceTierRejected)
        assertEquals(1, server.requestCount)
    }

    private class Renewing : BearerToken {
        val asked = ArrayList<Boolean>()
        override val refreshable = true
        override suspend fun get(fresh: Boolean): String { asked += fresh; return "token-${asked.size}" }
    }

    @Test fun `7_32 an ended sign-in is renewed once`() {
        val token = Renewing()
        with(Service.Responses, Options(token = token)) {
            answers(json("{}", 401), events(service.said("x")), json("{}", 401), json("{}", 401))
            ask()
            assertEquals(listOf("Bearer token-1", "Bearer token-2"), List(2) { request().getHeader("Authorization") })
            assertTrue(fails() is ModelError.Auth)
            assertEquals(listOf(false, true, false, true), token.asked)
        }
    }

    @Test fun `7_33 8_3 a key that no header can carry is refused before sending and not named`() = everyService({ Options(key = "sk-\u4e2dsecret\nx") }) {
        val error = fails()
        assertTrue(error is ModelError.IllegalHeader)
        assertFalse("secret" in generateSequence(error) { it.cause }.joinToString { it.toString() })
        assertEquals(0, server.requestCount)
    }

    @Test fun `own headers are sent, those of the adapter win`() = everyService({ Options(headers = mapOf("User-Agent" to "UA", "x-session" to "S", "Authorization" to "Basic x", "Anthropic-Version" to "1")) }) {
        answers(json(service.whole("x")))
        ask(stream = false)
        val sent = request()
        assertEquals(listOf("UA", "S"), listOf(sent.getHeader("User-Agent"), sent.getHeader("x-session")))
        assertEquals("application/json; charset=utf-8", sent.getHeader("Content-Type"))
        if (service == Service.Chat || service == Service.Responses) assertEquals(listOf("Bearer key-12345678"), sent.headers.values("Authorization"))
        if (service == Service.Anthropic) assertEquals(listOf("2023-06-01"), sent.headers.values("anthropic-version"))
        assertFalse("key-12345678" in sent.path!!)
    }

    @Test fun `9_2_10 empty texts are not sent as blocks`() = everyService {
        answers(json(service.whole("x")))
        ask(listOf(user(text("a")), ai(text("b")), user(text(""), picture), user(text(""))), stream = false)
        val sent = request().body.readUtf8()
        if (service == Service.Chat) assertFalse("\"text\":\"\"" in sent) else assertFalse("\"\"" in sent)
    }

    @Test fun `a broken tool schema is a programming error and nothing is sent`() = everyService {
        val error = runCatching { ask(tools = listOf(ToolSpec("bad", "d", "{oops"))) }.exceptionOrNull()
        assertEquals("Parameter schema for tool bad is not valid JSON", (error as IllegalArgumentException).message)
        assertEquals(0, server.requestCount)
    }

    @Test fun `the same question gives the same bytes, also with 200 tools`() = everyService {
        val many = List(200) { ToolSpec("t$it", "d", tap.parametersJsonSchema) }
        repeat(2) { answers(json(service.whole("x"))); ask(tools = many, stream = false) }
        assertEquals(request().body.readUtf8(), request().body.readUtf8())
    }

    @Test fun `room for the reply is the smallest known limit`() {
        assertEquals(8_000, OutputLimit.known(testCaps))
        assertEquals(5_000, OutputLimit.known(testCaps.copy(contextTokens = 20_000)))
        assertEquals(64_000, OutputLimit.known(testCaps.copy(contextTokens = 0, maxOutputTokens = 200_000)))
        assertNull(OutputLimit.known(testCaps.copy(maxOutputTokens = null)))
        assertEquals(32_000, OutputLimit.of(testCaps.copy(contextTokens = 0, maxOutputTokens = null)))
        assertEquals(25_000, OutputLimit.of(testCaps.copy(maxOutputTokens = null)))
    }
}
