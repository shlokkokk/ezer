package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.BearerToken
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.KeyLedger
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.OpenAiServiceTier
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal val testHttp: OkHttpClient = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()
internal val testCaps = Capabilities(true, true, 100_000, true, maxOutputTokens = 8_000)

/** Counts instead of throwing dice, and time stands still unless a test moves it. */
internal fun testOutside(elapsed: () -> Long = { 0 }, now: () -> Long = { 0 }): Outside {
    val count = AtomicInteger()
    return Outside(elapsed, now) { "r${count.incrementAndGet()}" }
}

internal class Options(
    val caps: Capabilities = testCaps, val effort: String? = null, val field: String? = null, val types: List<String>? = null, val plan: Boolean = false,
    val account: String? = null, val tier: OpenAiServiceTier? = null, val key: String = "key-12345678", val headers: Map<String, String> = emptyMap(),
    val token: BearerToken? = null, val more: (() -> String?)? = null, val ledger: KeyLedger? = null, val http: OkHttpClient = testHttp, val outside: Outside = testOutside(),
)

internal enum class Service(val base: String) {
    Chat("/v1") {
        override fun model(url: String, o: Options) = OpenAiCompatModel(url, o.key, "m", o.caps, o.http, o.field, o.headers, o.effort, o.more, o.ledger, o.outside)
        override fun said(text: String) = listOf("""{"choices":[{"delta":{"content":${quoted(text)}}}]}""", """{"choices":[{"delta":{},"finish_reason":"stop"}]}""", "[DONE]")
        override fun whole(text: String) = """{"choices":[{"message":{"content":${quoted(text)}},"finish_reason":"stop"}]}"""
        override fun failure(error: String) = """{"error":$error}"""
    },
    Anthropic("/v1") {
        override fun model(url: String, o: Options) = AnthropicModel(url, o.key, "m", o.caps, o.http, null, o.headers, o.effort, o.types, o.more, o.ledger, o.outside)
        override fun said(text: String) = listOf(
            """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":${quoted(text)}}}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""", """{"type":"message_stop"}""",
        )
        override fun whole(text: String) = """{"content":[{"type":"text","text":${quoted(text)}}],"stop_reason":"end_turn"}"""
        override fun failure(error: String) = """{"type":"error","error":$error}"""
    },
    Gemini("/v1beta") {
        override fun model(url: String, o: Options) = GeminiModel(url, o.key, "m", o.caps, o.http, o.headers, null, o.effort, o.more, o.ledger, o.outside)
        override fun said(text: String) = listOf(
            """{"candidates":[{"content":{"parts":[{"text":${quoted(text)}}]}}]}""", """{"candidates":[{"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":3}}""",
        )
        override fun whole(text: String) = """{"candidates":[{"content":{"parts":[{"text":${quoted(text)}}]},"finishReason":"STOP"}]}"""
        override fun failure(error: String) = """{"error":$error}"""
    },
    Responses("/v1") {
        override fun model(url: String, o: Options) =
            ResponsesModel(url, o.token ?: BearerToken.fixed(o.key), "m", o.caps, o.http, o.plan, o.headers, o.effort, o.account, o.tier, o.more, o.ledger, o.outside)
        override fun said(text: String) = listOf("""{"type":"response.output_text.delta","delta":${quoted(text)}}""", """{"type":"response.completed","response":{}}""")
        override fun whole(text: String) = """{"output":[{"type":"message","content":[{"type":"output_text","text":${quoted(text)}}]}]}"""
        override fun failure(error: String) = """{"type":"response.failed","response":{"error":$error}}"""
    };

    abstract fun model(url: String, o: Options): StreamingChatModel

    /** The events of a reply that is only [text]. */
    abstract fun said(text: String): List<String>
    abstract fun whole(text: String): String

    /** The events of [said] before the one that names the end. */
    fun half(text: String) = said(text).takeWhile { event -> ENDS.none { it in event } }

    /** An event that reports [error]. */
    abstract fun failure(error: String): String
}

private val ENDS = listOf("finish_reason", "stop_reason", "finishReason", "response.completed")

internal fun quoted(text: String) = JsonPrimitive(text).toString()
internal fun events(all: List<String>) = events(*all.toTypedArray())
internal fun events(vararg all: String) = stream(all.joinToString("") { "data: $it\n\n" })
internal fun stream(text: String): MockResponse = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(text)
internal fun json(body: String, status: Int = 200): MockResponse = MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)
internal fun user(vararg parts: Part, uncached: Boolean = false) = Message(Role.User, parts.toList(), Author.User, uncached)
internal fun ai(vararg parts: Part) = Message(Role.Assistant, parts.toList(), Author.Ezer)
internal fun results(vararg parts: Part) = Message(Role.Tool, parts.toList(), Author.Ezer)
internal fun text(text: String) = Part.Text(text)
internal val picture = Part.Image("AAAA", "image/jpeg", 10, 10)
internal val hello = listOf(user(text("hi")))
internal val tap = ToolSpec("tap", "Tap it", """{"type":"object","properties":{"a":{"type":"string"}}}""")
internal val back = ToolSpec("back", "Go back", """{"type":"object","properties":{}}""")

internal val ModelReply.text get() = parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
internal val ModelReply.calls get() = parts.filterIsInstance<Part.ToolCall>()

/** A fake service and one model that talks to it. */
internal class Fake(val service: Service, val options: Options = Options()) : AutoCloseable {
    val server = MockWebServer().also { it.start() }
    val model = service.model(server.url(service.base).toString(), options)
    val shown = ArrayList<String>()

    fun answers(vararg all: MockResponse) = apply { all.forEach(server::enqueue) }

    fun ask(messages: List<Message> = hello, tools: List<ToolSpec> = listOf(tap, back), stream: Boolean = true, system: String = "SYS"): ModelReply =
        runBlocking { if (stream) model.completeStreaming(system, messages, tools) { shown += it } else model.complete(system, messages, tools) }

    fun fails(messages: List<Message> = hello, stream: Boolean = true): Throwable = runCatching { ask(messages, stream = stream) }.exceptionOrNull() ?: throw AssertionError("It should fail")

    fun request() = server.takeRequest(2, TimeUnit.SECONDS) ?: throw AssertionError("No request")
    fun body(): JsonObject = Json.parseToJsonElement(request().body.readUtf8()).jsonObject

    override fun close() = server.shutdown()
}

internal fun everyService(options: () -> Options = { Options() }, test: Fake.() -> Unit) = Service.entries.forEach { with(it, options(), test) }
internal fun with(service: Service, options: Options = Options(), test: Fake.() -> Unit) = Fake(service, options).use {
    try { it.test() } catch (e: Throwable) { throw AssertionError("$service: $e", e) }
}
