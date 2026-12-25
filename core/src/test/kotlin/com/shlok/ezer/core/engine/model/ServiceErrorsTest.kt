package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.OpenAiServiceTier
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceErrorsTest {
    private fun name(status: Int, message: String, more: String = "", errors: ServiceErrors = ServiceErrors("m")): String =
        errors.of(status, null, ErrorText.of("""{"error":{"message":${quoted(message)}$more}}""")).let { if (it is ModelError.Server) "Server${it.status}" else it::class.simpleName!! }

    @Test fun `the table of 5_1 line by line`() {
        assertEquals("ModelNotAvailable", name(429, "Quota exceeded, limit: 0, model: m"))
        assertEquals("RateLimited", name(429, "limit: 60, requests per minute"))
        for (status in listOf(400, 403, 404)) {
            assertEquals("ToolsUnsupported", name(status, "This model does not support tools"))
            assertEquals("ToolsUnsupported", name(status, "No endpoints found that support tool use"))
            assertEquals("ModelNotAvailable", name(status, "The model has not been activated"))
            assertEquals("ModelNotAvailable", name(status, "You are not authorized to access this model"))
            assertEquals("ModelNotAvailable", name(status, "The model x has been deprecated"))
            assertEquals("ModelNotFound", name(status, "Model Not Exist"))
        }
        assertEquals("ReasoningEffortRejected", name(400, "Invalid value for reasoning_effort: 'max'"))
        assertEquals("ContentRefused", name(400, "no", ""","code":"content_filter""""))
        assertEquals("ContentRefused", name(400, "no", ""","code":"content_policy_violation""""))
        assertEquals("Auth", name(401, "bad"))
        assertEquals("QuotaExceeded", name(402, "pay"))
        for (status in listOf(403, 429, 400)) assertEquals("QuotaExceeded", name(status, "x", ""","code":"insufficient_quota""""))
        assertEquals("QuotaExceeded", name(400, "Your credit balance is too low"))
        assertEquals("RateLimited", name(429, "slow"))
        assertEquals("ModelNotFound", name(404, "nothing"))
        assertEquals("Auth", name(403, "no permission"))
        assertEquals("Server503", name(503, "secret text"))
        assertEquals("Server529", name(529, "x"))
        assertEquals("Server529", name(400, "x", ""","type":"overloaded_error""""))
        assertEquals("Server422", name(422, "x"))
        assertEquals("ContextTooLong", name(413, "big"))
        assertEquals("BadResponse", name(301, "moved"))
        assertEquals("Proxy", name(407, "login"))
        assertEquals("Auth", name(400, "API key not valid. Please pass a valid API key."))
    }

    @Test fun `7_35 only a text about the length means too long`() {
        for (long in listOf("This model's maximum context length is 8192 tokens", "prompt is too long: 200001 tokens > 200000 maximum", "Input is too long for requested model",
            "The input token count (5) exceeds the maximum number of tokens allowed (4)", "the request exceeds the available context size", "Your input exceeds the context window of this model",
            "Range of input length should be [1, 30720]", "Please reduce the length of the messages or completion", "input tokens exceed the configured limit", "Requested tokens exceed context window of 4096",
            "\u8f93\u5165\u8d85\u957f")) assertEquals(long, "ContextTooLong", name(400, long))
        for (other in listOf("context caching is not enabled", "tool name is too long", "max_tokens is too large", "string too long at messages[0].name", "invalid context id", "Too many images"))
            assertEquals(other, "Server400", name(400, other))
    }

    @Test fun `9_2_13 a country is no bad key`() {
        val error = ServiceErrors("m").of(403, null, ErrorText.of("""{"error":{"code":"unsupported_country_region_territory","message":"Country, region, or territory not supported"}}"""))
        assertEquals(403, (error as ModelError.ModelNotAvailable).status)
        assertEquals(false, keyRejectionOf(error)!!.record)
    }

    @Test fun `9_2_14 a full minute behind a 413 is waited for, unless it can never fit`() {
        val code = ""","code":"rate_limit_exceeded""""
        assertEquals("RateLimited", name(413, "Limit 6000, Used 5000, Requested 1500", code))
        assertEquals("ContextTooLong", name(413, "TPM: Limit 6000, Requested 9000", code))
    }

    @Test fun `the special words of Responses`() {
        val plan = ResponsesErrors("m", true, null, false)
        val key = ResponsesErrors("m", false, null, true)
        fun code(value: String, errors: ServiceErrors = key, status: Int = 400) = name(status, "x", ""","code":"$value"""", errors)
        assertEquals("ChatGptLimitReached", code("subscription_sharing_usage_limit_exceeded"))
        assertEquals("ChatGptNotEligible", code("subscription_sharing_user_not_eligible"))
        assertEquals("Server503", code("subscription_sharing_usage_unavailable"))
        assertEquals("BadResponse", code("subscription_sharing_route_not_supported"))
        assertEquals("Auth", code("chatpass_v2_scope_not_authorized"))
        assertEquals("ContextTooLong", code("context_length_exceeded"))
        assertEquals("QuotaExceeded", code("insufficient_quota"))
        assertEquals("ModelNotFound", code("model_not_found"))
        assertEquals("ContentRefused", code("content_filter"))
        assertEquals("Server500", code("server_error"))
        assertEquals("RateLimited", code("rate_limit_exceeded"))
        assertEquals("ChatGptLimitReached", code("rate_limit_exceeded", plan))
        assertEquals("ChatGptLimitReached", name(429, "x", errors = plan))
        assertEquals("ChatGptNotEligible", name(403, "x", errors = plan))
        assertEquals("AccountPlanNotAllowed", name(403, "x", errors = ResponsesErrors("m", false, "xAI", false)))
        assertEquals("Auth", name(403, "x", errors = key))
        assertEquals("ServiceTierRejected", name(400, "x", ""","param":"service_tier"""", key))
        assertEquals("Server400", name(400, "x", ""","param":"service_tier"""", plan))
    }

    @Test fun `9_1_E 9_2_3 9_2_4 an error in a 200 answer counts like the same error with a status`() = everyService({ Options(tier = OpenAiServiceTier.Fast) }) {
        val wanted = mapOf(
            """{"message":"Rate limit","code":429}""" to "RateLimited", """{"code":"429"}""" to "RateLimited", """{"type":"rate_limit_error"}""" to "RateLimited",
            """{"code":502,"message":"x"}""" to "Server502", """{"code":"server_error"}""" to "Server500", """{"type":"overloaded_error"}""" to "Server529",
            """{"code":"server_is_overloaded"}""" to "Server503", """{"code":"slow_down"}""" to "Server503", """{"code":503,"status":"UNAVAILABLE"}""" to "Server503",
            """{"code":401,"message":"bad"}""" to "Auth", """{"type":"authentication_error"}""" to "Auth", """{"code":"insufficient_quota"}""" to "QuotaExceeded",
            """{"code":"content_filter"}""" to "ContentRefused", """{"message":"maximum context length is 5 tokens"}""" to "ContextTooLong", """{"message":"odd"}""" to "BadResponse", "\"odd\"" to "BadResponse",
        )
        for ((error, name) in wanted) {
            answers(events(service.failure(error)), json("""{"error":$error}"""))
            for (stream in listOf(true, false)) {
                val seen = fails(stream = stream)
                assertEquals(error, name, if (seen is ModelError.Server) "Server${seen.status}" else seen::class.simpleName)
                if (seen is ModelError.BadResponse) assertEquals(stream, seen.inStream)
            }
        }
    }

    @Test fun `an error after the first text is an error and no half reply`() = everyService {
        answers(events(service.half("half") + service.failure("""{"code":429}""")))
        assertTrue(fails() is ModelError.RateLimited)
    }

    @Test fun `a failed reply of Responses without a reason is an error in the stream`() = with(Service.Responses) {
        answers(events("""{"type":"response.failed","response":{}}"""), events("""{"type":"error","code":"rate_limit_exceeded","message":"m"}"""), json("""{"status":"failed","output":[]}"""))
        assertTrue((fails() as ModelError.BadResponse).inStream)
        assertTrue(fails() is ModelError.RateLimited)
        assertTrue(fails() is ModelError.BadResponse)
    }

    @Test fun `a refusal inside a reply is refused content`() {
        val refusals = mapOf(
            Service.Chat to listOf("""{"choices":[{"message":{"content":null,"refusal":"No."},"finish_reason":"stop"}]}""", """{"choices":[{"message":{"content":""},"finish_reason":"content_filter"}]}"""),
            Service.Anthropic to listOf("""{"content":[],"stop_reason":"refusal"}"""),
            Service.Gemini to listOf("""{"promptFeedback":{"blockReason":"SAFETY"}}""", """{"candidates":[{"finishReason":"SAFETY"}]}"""),
            Service.Responses to listOf("""{"output":[{"type":"message","content":[{"type":"refusal","refusal":"No"}]}]}""", """{"output":[],"incomplete_details":{"reason":"content_filter"}}"""),
        )
        for ((service, all) in refusals) for (one in all) for (stream in listOf(true, false)) with(service) {
            answers(json(one))
            assertTrue(fails(stream = stream) is ModelError.ContentRefused)
        }
    }

    @Test fun `7_37 a web page as error text is never shown`() = everyService {
        answers(MockResponse().setResponseCode(404).setBody("<!DOCTYPE html><b>nginx</b>"))
        assertEquals("", (fails() as ModelError.ModelNotFound).detail)
    }

    @Test fun `8_3 no key and no own header value stands in an error`() = everyService({ Options(headers = mapOf("x-own" to "own-value-1")) }) {
        for (status in listOf(400, 404, 422)) {
            answers(json("""{"error":{"message":"no key-12345678 and own-value-1"}}""", status))
            val said = fails().let { "$it ${it.message} ${(it as? ModelError.Server)?.detail} ${(it as? ModelError.ModelNotFound)?.detail}" }
            assertFalse(said, "12345678" in said || "own-value" in said)
        }
    }

    @Test fun `a long error text is cut without splitting a letter`() {
        val detail = ErrorText.of("""{"error":"${"a".repeat(159)}${"\uD83D\uDE00".repeat(9)}"}""").detail
        assertEquals("a".repeat(159) + "…", detail)
    }

    @Test fun `nasty error bodies are read somehow`() = everyService {
        for (body in listOf("", "null", "[]", "{", "\"x\"", "{\"error\":null}", "{\"error\":[1]}", "{\"message\":5}", "[".repeat(20_000), "{\"a\":".repeat(9_000), "\u0000\u0001")) {
            answers(json(body, 418))
            assertEquals(418, (fails() as ModelError.Server).status)
        }
    }

    @Test fun `9_2_12 the time to wait is read in every form`() {
        val now = 1_700_000_000_000
        fun wait(header: String?, text: String = "") = WaitTime.of(header, text, now)
        assertEquals(3_000L, wait("3"))
        assertEquals(2_500L, wait("2.5"))
        assertEquals(0L, wait("0"))
        assertEquals(20_000L, wait("Tue, 14 Nov 2023 22:13:40 GMT"))
        assertEquals(0L, wait("Tue, 14 Nov 2000 22:13:40 GMT"))
        assertNull(wait("-1"))
        assertNull(wait("abc"))
        assertEquals(500L, wait(null, "try again in 500ms"))
        assertEquals(150_000L, wait("", "Please try again in 2m30s."))
        assertEquals(120_000L, wait(null, "try again in 2 minutes"))
        assertEquals(6_200L, wait(null, "please try again in 6.2s"))
        assertEquals(20_000L, wait(null, "retry after 20 seconds"))
        assertEquals(3_000L, wait(null, "wait 3"))
        assertEquals(24 * 3_600_000L, wait("999999999"))
        assertNull(wait(null, "wait for the 3 bears"))
    }

    @Test fun `5_2 which errors pass by themselves`() {
        for (e in listOf(ModelError.RateLimited(null), ModelError.Network(), ModelError.StreamCut(), ModelError.Server(500), ModelError.Server(529), ModelError.BadResponse("x", inStream = true))) assertTrue(ModelErrors.transient(e))
        for (e in listOf(ModelError.Auth(), ModelError.Server(429), ModelError.Server(400), ModelError.BadResponse("x"), ModelError.ContextTooLong(), ModelError.ContentRefused(), IllegalStateException())) assertFalse(ModelErrors.transient(e))
    }

    /** Status, body and wanted error of real answers. */
    @Test fun `error answers of real services`() {
        val long = listOf(
            """{"error":{"code":400,"message":"request (25123 tokens) exceeds the available context size (16384 tokens), try increasing it","type":"exceed_context_size_error","n_prompt_tokens":25123,"n_ctx":16384}}""",
            """{"error":{"code":400,"message":"input (25123 tokens) is larger than the max context size (16384 tokens). skipping","type":"exceed_context_size_error","n_prompt_tokens":25123,"n_ctx":16384}}""",
            """{"object":"error","message":"The input (25123 tokens) is longer than the model's context length (16384 tokens).","type":"BadRequestError","param":null,"code":400}""",
            """{"error":{"message":"Your input exceeds the context window of this model. Please adjust your input and try again."}}""",
            """{"error":{"message":"The decoder prompt (length 25123) is longer than the maximum model length of 16384. Make sure that `max_model_len` is no smaller than the number of text tokens plus multimodal tokens. For image inputs, the number of image tokens depends on the number of images, and possibly their aspect ratios as well.","type":"BadRequestError","param":null,"code":400}}""",
            """{"error":"Trying to keep the first 15857 tokens when context the overflows. However, the model is loaded with context length of only 4096 tokens, which is not enough. Try to load the model with a larger context length, or provide a shorter input. Error Data: n/a, Additional Data: n/a"}""",
            """{"error":"The number of tokens to keep from the initial prompt is greater than the context length. Try to load the model with a larger context length, or provide a shorter input. Error Data: n/a, Additional Data: n/a"}""",
            """{"error":{"type":"invalid_request_error","message":"prompt is too long: 250000 tokens"}}""",
            """{"type":"error","error":{"type":"invalid_request_error","message":"input length and max_tokens exceed context limit: 199926 + 21333 > 200000"}}""",
            "context_length_exceeded", "exceeds the maximum context", "This model's maximum context length is 8192 tokens",
            """{"error":{"code":400,"status":"INVALID_ARGUMENT","message":"The input token count (1200000) exceeds the maximum number of tokens allowed (1048576)."}}""",
        )
        val wanted = long.map { Triple(400, it, "ContextTooLong") } + listOf(
            Triple(400, """{"error":{"message":"Invalid value for 'context': expected a string"}}""", "Server400"),
            Triple(400, """{"error":{"message":"Invalid type for 'messages[1].content': expected a string","input":"how big is your context window?"}}""", "Server400"),
            Triple(400, """{"error":{"message":"Invalid 'tools[3].function.name': string too long. Expected a string with maximum length 64, but got a string with length 67 instead."}}""", "Server400"),
            Triple(400, """{"error":{"message":"m does not support tools"}}""", "ToolsUnsupported"),
            Triple(400, """{"error":{"message":"Your credit balance is too low"}}""", "QuotaExceeded"),
            Triple(403, """{"error":{"code":"insufficient_quota"}}""", "QuotaExceeded"),
            Triple(403, """{"error":{"message":"not authorized to access this model"}}""", "ModelNotAvailable"),
            Triple(403, """{"error":{"type":"permission_error","message":"Your organization does not have access to the model"}}""", "ModelNotAvailable"),
            Triple(403, """{"error":{"message":"Your API key is not supported for this endpoint"}}""", "Auth"),
            Triple(429, """{"error":{"message":"Rate limit reached, limit: 60"}}""", "RateLimited"),
            Triple(400, """{"error":{"code":400,"status":"INVALID_ARGUMENT","message":"Request contains an invalid argument."}}""", "Server400"),
            Triple(400, """{"error":{"code":400,"status":"INVALID_ARGUMENT","message":"API key not valid. Please pass a valid API key."}}""", "Auth"),
            Triple(400, """{"error":{"code":400,"status":"INVALID_ARGUMENT","message":"Model not found"}}""", "ModelNotFound"),
            Triple(401, """{"error":{"code":401,"status":"UNAUTHENTICATED"}}""", "Auth"),
            Triple(403, """{"error":{"code":403,"status":"PERMISSION_DENIED"}}""", "Auth"),
            Triple(403, """{"error":{"code":403,"status":"PERMISSION_DENIED","message":"You are not authorized to access this model"}}""", "ModelNotAvailable"),
            Triple(429, """{"error":{"code":429,"status":"RESOURCE_EXHAUSTED"}}""", "RateLimited"),
            Triple(404, """{"error":{"code":404,"status":"NOT_FOUND","message":"nothing here"}}""", "ModelNotFound"),
            Triple(404, """{"error":{"code":404,"status":"NOT_FOUND","message":"This model is no longer available."}}""", "ModelNotAvailable"),
        )
        val wrong = wanted.mapNotNull { (status, body, name) ->
            val seen = ServiceErrors("m").of(status, null, ErrorText.of(body)).let { if (it is ModelError.Server) "Server${it.status}" else it::class.simpleName!! }
            if (seen == name) null else "$seen instead of $name for $status $body"
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    @Test fun `errors of real services in the middle of a stream`() = with(Service.Chat) {
        val wanted = mapOf(
            """{"message":"The input (25123 tokens) is longer than the model's context length (16384 tokens)."}""" to "ContextTooLong",
            """{"message":"The input (25123 tokens) is longer than the model's context length (16384 tokens).","code":400}""" to "ContextTooLong",
            """{"message":"bad input"}""" to "BadResponse", """{"message":"bad input","code":400}""" to "BadResponse",
            """{"message":"Error in input stream","type":"BadRequestError","code":400}""" to "BadResponse", """{"message":"Error in input stream"}""" to "BadResponse",
            """{"type":"rate_limit_error"}""" to "RateLimited", """{"code":"rate_limit_exceeded"}""" to "RateLimited",
            """{"message":"registry.ollama.ai/library/gemma:2b does not support tools"}""" to "ToolsUnsupported",
            """{"message":"Function calling is not supported for this model"}""" to "ToolsUnsupported",
            """{"code":"model_not_found"}""" to "ModelNotFound", """{"message":"gpt-4o is not supported for this endpoint"}""" to "ModelNotAvailable",
        )
        for ((error, name) in wanted) {
            answers(events(service.failure(error)))
            assertEquals(error, name, fails()::class.simpleName)
        }
        for (odd in listOf("""{"choices":[]}""", """{"foo":1}""")) {
            answers(events(odd, "[DONE]"))
            assertTrue(odd, ModelErrors.transient(fails()))
        }
    }
}
