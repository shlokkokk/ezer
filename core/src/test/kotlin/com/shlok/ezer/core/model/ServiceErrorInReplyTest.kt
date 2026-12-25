package com.shlok.ezer.core.model

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Errors that a service puts into a stream or into an answer with status 200. */
class ServiceErrorInReplyTest {
    private lateinit var server: MockWebServer
    private val caps = Capabilities(toolCalls = true, vision = false, contextTokens = 32_000, reasoning = false)
    private val user = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.User))
    private val base get() = server.url("/v1").toString().trimEnd('/')

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun chat() = OpenAiCompatModel(base, "k", "m", caps, OkHttpClient())
    private fun responses(plan: Boolean = false) = ResponsesModel(base, BearerToken.fixed("k"), "m", caps, OkHttpClient(), plan)
    private fun stream(vararg data: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody(data.joinToString("") { "data: $it\n\n" })
    private fun whole(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private suspend fun errorOf(model: StreamingChatModel, vararg data: String): Throwable {
        server.enqueue(stream(*data))
        return runCatching { model.completeStreaming("s", user, emptyList()) {} }.exceptionOrNull() ?: throw AssertionError("no error for ${data.last()}")
    }

    private suspend fun chatError(error: String) = errorOf(chat(), """{"choices":[{"delta":{"content":"Hi"}}]}""", """{"error":$error}""")
    private suspend fun failed(error: String, plan: Boolean = false) =
        errorOf(responses(plan), """{"type":"response.failed","response":{"status":"failed","error":$error}}""")

    @Test fun anErrorFieldThatIsNullIsNoError() = runTest {
        server.enqueue(stream("""{"error":null,"choices":[{"delta":{"content":"Hi"}}]}""", """{"error":null,"choices":[{"delta":{},"finish_reason":"stop"}]}""", "[DONE]"))
        assertEquals(listOf(Part.Text("Hi")), chat().completeStreaming("s", user, emptyList()) {}.parts)
    }

    @Test fun aBusyServiceInTheMiddleOfAStreamIsTriedAgain() = runTest {
        val limited = chatError("""{"message":"Rate limit, try again in 7s","code":429}""")
        assertEquals(7_000L, (limited as ModelError.RateLimited).retryAfterMs)
        for ((error, status) in listOf(
            """{"message":"Bad gateway","code":502}""" to 502, """{"message":"x","code":"503"}""" to 503,
            """{"message":"x","code":"server_error"}""" to 500, """{"message":"x","type":null,"code":"overloaded_error"}""" to 529,
        )) {
            val e = chatError(error)
            assertEquals(error, status, (e as? ModelError.Server)?.status)
            assertTrue(error, ModelErrors.transient(e))
        }
        assertTrue(ModelErrors.transient(chatError("""{"message":"Something went wrong"}""")))
    }

    @Test fun aRequestThatCannotWorkIsNotTriedAgain() = runTest {
        assertTrue(chatError("""{"message":"Incorrect key","code":401}""") is ModelError.Auth)
        assertTrue(chatError("""{"message":"x","type":"invalid_request_error","code":"invalid_api_key"}""") is ModelError.Auth)
        assertTrue(chatError("""{"message":"No credits","code":402}""") is ModelError.QuotaExceeded)
        assertTrue(chatError("""{"message":"x","type":"insufficient_quota","code":429}""") is ModelError.QuotaExceeded)
        assertTrue(chatError("""{"message":"x","code":"content_filter"}""") is ModelError.ContentRefused)
        assertTrue(chatError("""{"message":"This exceeds the maximum context length","code":500}""") is ModelError.ContextTooLong)
        for (error in listOf("""{"message":"bad","code":400}""", """{"message":"bad","type":"invalid_request_error"}""", """{"message":"bad","code":"odd_word"}"""))
            assertFalse(error, ModelErrors.transient(chatError(error)))
    }

    @Test fun aBusyResponsesServiceIsTriedAgain() = runTest {
        for (code in listOf("server_is_overloaded", "slow_down")) {
            for (plan in listOf(false, true)) assertEquals(503, (failed("""{"code":"$code","message":"busy"}""", plan) as? ModelError.Server)?.status)
        }
        for (error in listOf("""{"code":null,"message":"An error occurred"}""", "null")) {
            assertTrue(error, ModelErrors.transient(failed(error)))
        }
        assertTrue(ModelErrors.transient(errorOf(responses(), """{"type":"error","code":null,"message":"An error occurred"}""")))
    }

    @Test fun aResponsesErrorThatCannotWorkIsNotTriedAgain() = runTest {
        assertTrue(failed("""{"code":"invalid_api_key","message":"x"}""") is ModelError.Auth)
        assertFalse(ModelErrors.transient(failed("""{"code":"invalid_prompt","message":"x"}""")))
        assertFalse(ModelErrors.transient(errorOf(responses(), """{"type":"error","error":{"type":"invalid_request_error","code":null,"message":"x"}}""")))
        assertTrue("the plan limit is not a short wait", failed("""{"type":"rate_limit_error","message":"x"}""", plan = true) is ModelError.ChatGptLimitReached)
    }

    @Test fun aCallCutByTheOutputLimitIsReportedAsCut() = runTest {
        server.enqueue(stream(
            """{"type":"response.output_item.done","item":{"type":"function_call","call_id":"c1","name":"tap","arguments":"{\"a\":\"hal"}}""",
            """{"type":"response.incomplete","response":{"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"}}}""",
        ))
        assertEquals(StopReason.MaxTokens, responses().complete("s", user, emptyList()).stopReason)
    }

    @Test fun anErrorInsideAnAnswerWithStatus200CountsLikeItsStatus() = runTest {
        val pool = ArrayDeque(listOf("k1", "k2"))
        val rejected = mutableListOf<Pair<String, Int>>()
        val model = OpenAiCompatModel(base, null, "m", caps, OkHttpClient(), keySupplier = { pool.firstOrNull() },
            keyLedger = { key, _, status -> rejected += key to status; pool.remove(key) })
        server.enqueue(whole("""{"error":{"message":"slow down","code":429},"choices":null}"""))
        server.enqueue(whole("""{"error":null,"choices":[{"message":{"content":"ok"},"finish_reason":"stop"}]}"""))
        assertEquals(listOf(Part.Text("ok")), model.complete("s", user, emptyList()).parts)
        assertEquals(listOf("k1" to 429), rejected)

        server.enqueue(whole("""{"error":{"message":"down","code":502}}"""))
        val e = runCatching { chat().complete("s", user, emptyList()) }.exceptionOrNull()
        assertEquals(502, (e as? ModelError.Server)?.status)
    }

    @Test fun aCountryThatIsNotServedDoesNotMarkTheKeyAsWrong() {
        val body = """{"error":{"code":"unsupported_country_region_territory","message":"Country, region, or territory not supported"}}"""
        val error = ModelHttp.openAiError(403, null, body, "m")
        assertEquals(false, keyRejectionOf(error)?.record)
        assertTrue(ModelHttp.openAiError(403, null, """{"error":{"message":"Forbidden"}}""", "m") is ModelError.Auth)
    }
}
