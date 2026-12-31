package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ApiKeyText
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.KeyPoolManager
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.OpenAiServiceTier
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.PromptCaching
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.net.ProxyFailure
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import com.shlok.ezer.core.model.ModelErrors as OldErrors
import com.shlok.ezer.core.model.keyRejectionOf as oldRejectionOf
import com.shlok.ezer.core.model.withBackups as oldWithBackups

/** The same questions and answers through the part in use and this one. Each difference needs a reason from [ModelDifferences]. */
class ModelOldNewTest {
    private val random = Random(20261225)
    private fun <T> List<T>.any1(): T = this[random.nextInt(size)]
    private fun chance(percent: Int) = random.nextInt(100) < percent

    private fun same(cases: List<Case>) {
        val wrong = cases.mapNotNull { case ->
            val (old, new) = bench.both(case)
            if (old == new || ModelDifferences.reason(case, old, new) != null) null else "${case.service} ${case.about} stream=${case.stream}\n  OLD ${old.unlike(new)}\n  NEW ${new.unlike(old)}"
        }
        assertTrue("${wrong.size} of ${cases.size} differ\n" + wrong.joinToString("\n").take(400_000), wrong.isEmpty())
    }

    // Requests

    private val schemas = listOf(
        tap.parametersJsonSchema, back.parametersJsonSchema,
        """{"type":"object","properties":{"a":{"type":"string","enum":["x",1]},"n":{"type":["integer","null"],"minimum":1,"exclusiveMinimum":0},"o":{"type":"object","additionalProperties":true},"l":{"type":"array"},"c":{"const":"k"},"u":{"anyOf":[{"type":"string"},{"type":"null"}]}},"required":["a"],"additionalProperties":false}""",
        """{"type":"object","properties":{"l":{"type":"array","items":{"type":"object","properties":{"const":{"type":"number","default":2}},"required":["const","no"]}},"i":{"items":[{"type":"string"}]},"d":{"description":"any"},"c":{"const":3},"m":{"oneOf":[{"type":"string"},{"type":"integer"}]},"z":{"type":"null"}}}""",
        "{}", """{"type":"object"}""",
    )

    private fun thought(service: Service) = Part.Thinking(listOf("T", "", "two\nlines").any1(), when (random.nextInt(4)) {
        0 -> null
        1 -> ThoughtPlace(bench.server.url("/v1/chat/completions").toString(), listOf("reasoning_content", "reasoning", "thinking_chunks").any1()).write().takeIf { service == Service.Chat }
        2 -> SignedThought.signature(bench.server.url("/v1/messages").toString(), "SIG").takeIf { service == Service.Anthropic }
        else -> SignedThought.redacted(listOf(bench.server.url("/v1/messages").toString(), "https://other.example/v1/messages").any1(), "RED").takeIf { service == Service.Anthropic }
    })

    private fun conversation(service: Service): List<Message> = buildList {
        var id = 0
        val texts = listOfNotNull("one", "zwei \u4e2d\uD83D\uDE00", "a\nb", "\"quoted\" \\ </x>", "x".repeat(300), " ".takeIf { service != Service.Anthropic })
        repeat(1 + random.nextInt(5)) {
            if (chance(15)) add(Message(Role.System, listOf(text(texts.filter { it.isNotBlank() }.any1())), com.shlok.ezer.core.model.Author.Ezer))
            add(user(*List(1 + random.nextInt(3)) { if (chance(25)) picture else text(texts.any1()) }.toTypedArray()))
            if (chance(80)) {
                val calls = List(random.nextInt(3)) {
                    Part.ToolCall("i${id++}", listOf("tap", "back").any1(), listOf("{}", """{"a": "x", "n":1.0}""", "[1", "", """{"a":{"b":[null,true]}}""").any1(), when (service) {
                        Service.Gemini -> listOf(null, "GSIG").any1()
                        Service.Responses -> listOf(null, """[{"type":"reasoning","summary":[],"encrypted_content":"ENC"}]""").any1()
                        else -> null
                    })
                }
                val said = List(if (calls.isEmpty()) 1 else random.nextInt(3)) { text(texts.any1()) }
                add(ai(*(List(random.nextInt(2)) { thought(service) } + said + calls).toTypedArray()))
                if (calls.isNotEmpty()) add(results(*(calls.map { Part.ToolResult(it.id, listOf("R", "{\"ok\":false}", if (service == Service.Chat) "S" else "").any1(), chance(20)) } + if (chance(20)) listOf(picture) else emptyList()).toTypedArray()))
            }
        }
        if (chance(30)) add(user(text("tail"), uncached = true))
    }

    @Test fun `requests are the same byte for byte`() = same(List(500) { n ->
        val service = Service.entries[n % 4]
        val caps = Capabilities(true, chance(80), listOf(0, 20_000, 200_000).any1(), true, maxOutputTokens = listOf(null, 8_000, 100_000).any1(), promptCaching = PromptCaching.entries.any1())
        val types = listOf(null, listOf("adaptive"), listOf("adaptive", "disabled"), listOf("enabled"), emptyList()).any1()
        Case(
            "request $n $types", service, listOf(json(service.whole("ok"))), conversation(service), List(random.nextInt(4)) { ToolSpec("t$it", "D $it", schemas.any1()) }, stream = false, single = chance(30),
            system = listOf("SYS", "two\nlines").any1(),
            options = Options(caps, listOf(null, "low", "high", "none").any1(), listOf(null, "reasoning_content").any1(), types,
                plan = chance(20), tier = listOf(null, OpenAiServiceTier.Fast).any1(), headers = listOf(emptyMap(), mapOf("User-Agent" to "UA/1", "x-session" to "S")).any1()),
        )
    })

    @Test fun `empty and odd conversations`() = same(Service.entries.flatMap { service ->
        listOf(
            emptyList(), listOf(user()), listOf(ai()), listOf(user(text(""))), listOf(user(text(""), picture)), listOf(ai(text(""))), hello + ai(text("")) + user(text("x")), listOf(Message(Role.System, listOf(text("x"), text("y")), com.shlok.ezer.core.model.Author.Ezer)),
            listOf(user(text("a"), text(""), text("b"))), hello + results(Part.ToolResult("gone", "r", false)), hello + ai(Part.ToolCall("i", "tap", "{\"a\": oops}")) + results(Part.ToolResult("i", "r", false)),
            hello + ai(Part.ToolCall("i", "tap", "{}")) + results(Part.ToolResult("i", "", false)), listOf(user(text(" ")), user(text("b"))),
            hello + ai(text("a"), Part.ToolCall("i", "tap", "{}", "[{\"type\":\"reasoning\",\"encrypted_content\":\"E\"}]"), Part.ToolCall("j", "tap", "{}", "SIG")),
        ).flatMapIndexed { n, messages -> listOf("SYS", "").map { Case("odd $n '$it'", service, listOf(json(service.whole("ok"))), messages, if (n == 0) listOf(ToolSpec("t", "d", """{"type":"object","properties":{"e":{}}}""")) else listOf(tap, back), stream = false, system = it, options = Options(testCaps.copy(promptCaching = PromptCaching.Explicit))) } }
    })

    // Replies

    private val pieces = mapOf(
        Service.Chat to listOf(
            """{"choices":[{"delta":{"role":"assistant","content":""}}]}""", """{"choices":[{"delta":{"reasoning_content":"hm "}}]}""", """{"choices":[{"delta":{"reasoning":"R"}}]}""", """{"choices":[{"delta":{"content":"Hello "}}]}""", """{"choices":[{"delta":{"content":"\ud83d\ude00\n"}}]}""",
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"tap","arguments":"{\"a\":"}}]}}]}""", """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"x\"}"}}]}}]}""", """{"choices":[{"delta":{"tool_calls":[{"index":1,"id":"c2","function":{"name":"back","arguments":""}}]}}]}""",
            """{"choices":[],"usage":{"prompt_tokens":10,"completion_tokens":7,"prompt_tokens_details":{"cached_tokens":40},"completion_tokens_details":{"reasoning_tokens":3}}}""", """{"choices":[{"delta":{},"finish_reason":"stop"}]}""", """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""", """{"choices":[{"delta":{},"finish_reason":"length"}]}""", """{"choices":[{"delta":{},"finish_reason":"odd"}]}""", "[DONE]",
        ),
        Service.Anthropic to listOf(
            """{"type":"message_start","message":{"usage":{"input_tokens":3,"cache_read_input_tokens":4,"cache_creation_input_tokens":2,"output_tokens":1}}}""", """{"type":"ping"}""",
            """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":""}}""", """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"hm"}}""", """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"SIG"}}""",
            """{"type":"content_block_start","index":1,"content_block":{"type":"redacted_thinking","data":"RED"}}""", """{"type":"content_block_start","index":2,"content_block":{"type":"text","text":""}}""", """{"type":"content_block_delta","index":2,"delta":{"type":"text_delta","text":"Hello"}}""",
            """{"type":"content_block_start","index":3,"content_block":{"type":"tool_use","id":"t1","name":"tap","input":{}}}""", """{"type":"content_block_delta","index":3,"delta":{"type":"input_json_delta","partial_json":"{\"a\":\"x\"}"}}""", """{"type":"content_block_stop","index":3}""",
            """{"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":9}}""", """{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}""", """{"type":"message_stop"}""",
        ),
        Service.Gemini to listOf(
            """{"candidates":[{"content":{"parts":[{"text":"hm","thought":true}]}}]}""", """{"candidates":[{"content":{"parts":[{"text":"Hello","thoughtSignature":"TXT"}]}}]}""", """{"candidates":[{"content":{"parts":[{"text":""}]}}]}""",
            """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"tap","args":{"a":"x"}},"thoughtSignature":"GSIG"},{"functionCall":{"id":"own","name":"back"}}]}}]}""", """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"back","args":{}}}]}}]}""",
            """{"candidates":[{"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":5,"thoughtsTokenCount":2,"cachedContentTokenCount":3}}""", """{"candidates":[{"finishReason":"MAX_TOKENS"}]}""", """{"candidates":[{"finishReason":"OTHER"}]}""", """{"usageMetadata":{"promptTokenCount":4}}""",
        ),
        Service.Responses to listOf(
            """{"type":"response.created"}""", """{"type":"response.output_text.delta","delta":"Hello"}""", """{"type":"response.output_item.done","item":{"type":"reasoning","id":"r1","status":"completed","summary":[{"type":"summary_text","text":"hm"},{"type":"summary_text","text":"so"}],"encrypted_content":"ENC"}}""",
            """{"type":"response.output_item.done","item":{"type":"message","id":"m1","role":"assistant","content":[{"type":"output_text","text":"Hello"}]}}""", """{"type":"response.output_item.done","item":{"type":"function_call","id":"fc","call_id":"c1","name":"tap","arguments":"{\"a\":\"x\"}"}}""", """{"type":"response.output_item.done","item":{"type":"function_call","id":"fc2","call_id":"c2","name":"back","arguments":""}}""",
            """{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":6,"input_tokens_details":{"cached_tokens":4},"output_tokens_details":{"reasoning_tokens":2}}}}""", """{"type":"response.completed","response":{"output":[{"type":"message","content":[{"type":"output_text","text":"A"},{"type":"output_text","text":"B"}]}]}}""", """{"type":"response.incomplete","response":{"incomplete_details":{"reason":"max_output_tokens"}}}""", """{"type":"response.incomplete","response":{"incomplete_details":{"reason":"odd"}}}""",
        ),
    )

    @Test fun `streams with any events left out`() = same(List(400) { n ->
        val service = Service.entries[n % 4]
        val ends = listOf("\n\n", "\r\n\r\n")
        val end = ends.any1()
        val keep = 40 + random.nextInt(60)
        Case("stream $n", service, listOf(stream(pieces.getValue(service).filter { chance(keep) }.joinToString("") { (if (chance(10)) ": ping$end" else "") + "data: $it$end" })), stream = chance(80))
    })

    private fun chat(message: String, finish: String = "\"stop\"", more: String = "") = """{"choices":[{"message":$message,"finish_reason":$finish}]$more}"""

    @Test fun `whole replies`() = same(mapOf(
        Service.Chat to listOf(
            chat("""{"content":"x"}""", more = ""","usage":{"prompt_tokens":4,"completion_tokens":2,"prompt_tokens_details":{"cached_tokens":0}}"""), chat("""{"content":"x"}""", more = ""","usage":{"prompt_cache_hit_tokens":4,"prompt_cache_miss_tokens":2}"""), chat("""{"content":"x"}""", "null"),
            chat("""{"content":[{"type":"thinking","thinking":[{"type":"text","text":"T"}]},{"type":"text","text":"A"},{"type":"text","text":"B"}]}"""), chat("""{"content":null,"refusal":"No."}"""), chat("""{"content":"x"}""", "\"content_filter\""), chat("""{"content":null}"""),
            """{"choices":[{"message":{"stringContent":"A","toolCalls":[{"id":"c","function":{"name":"tap","arguments":"{}"}}]},"finishReason":"tool_calls"}],"usage":{"promptTokens":4,"completionTokens":2,"promptTokensDetails":{"cachedTokens":1}}}""",
            chat("""{"tool_calls":[{"id":"c","function":{"name":"tap","arguments":{"a":1}}}]}""", "\"tool_calls\""), chat("""{"tool_calls":[{"function":{"name":"tap","arguments":"{}"}}]}""", "\"tool_calls\""), chat("""{"content":"x","tool_calls":[{"id":"c","function":{"name":"tap","arguments":"{}"}}]}"""),
            chat("""{"content":"x","reasoning":"R","reasoning_content":"C"}"""), """{"choices":[]}""", "{}", "[]", "{oops", "", "<html></html>",
        ),
        Service.Anthropic to listOf("end_turn", "pause_turn", "refusal", "stop_sequence", "max_tokens", "tool_use").map { """{"content":[{"type":"text","text":"x"},{"type":"thinking","thinking":"T","signature":"S"},{"type":"tool_use","id":"t","name":"tap","input":{"a":1}},{"type":"text","text":"y"}],"stop_reason":"$it","usage":{"input_tokens":1}}""" } +
            listOf("{}", """{"content":[]}""", "{oops", ""),
        Service.Gemini to listOf("STOP", "SAFETY", "OTHER", "MALFORMED_FUNCTION_CALL", "MAX_TOKENS").flatMap { listOf("""{"candidates":[{"finishReason":"$it","content":{"parts":[{"text":"a"},{"text":"b"},{"functionCall":{"name":"tap","args":{}}}]}}]}""", """{"candidates":[{"finishReason":"$it"}]}""") } +
            listOf("{}", """{"candidates":[]}""", """{"promptFeedback":{"blockReason":"SAFETY"}}""", "{oops", ""),
        Service.Responses to listOf("""{"output":[{"type":"message","content":[{"type":"output_text","text":"A"},{"type":"output_text","text":"B"}]},{"type":"message","content":[{"type":"output_text","text":"C"}]},{"type":"function_call","call_id":"c","name":"tap","arguments":"{}"}]}""",
            """{"output":[{"type":"message","content":[{"type":"refusal","refusal":"No"}]}]}""", """{"output":[],"incomplete_details":{"reason":"content_filter"}}""", "{}", "{oops", ""),
    ).flatMap { (service, all) -> all.flatMap { body -> listOf(true, false).map { Case(body, service, listOf(json(body)), stream = it) } } })

    @Test fun `streams that break or make no sense`() = same(Service.entries.flatMap { service ->
        listOf(stream(""), stream("data: {oops\n\n"), stream("data: [DONE]\n\n"), stream("data: {}\n\n"), events(service.half("cut")), MockResponse().setHeader("Content-Type", "text/html").setBody("<html></html>"),
            stream("\uFEFF" + "data: ${service.said("x").joinToString("\n\ndata: ")}\n\n"), stream("data: ${service.said("x").joinToString("\r\rdata: ")}\r\r"), events(service.said("x")).setHeader("Content-Type", "application/json"), events(service.said("x")).setHeader("Content-Type", "text/plain"),
            json(service.whole("x")).setHeader("Content-Type", "text/event-stream"),
        ).flatMapIndexed { n, answer -> listOf(true, false).map { Case("broken $n", service, listOf(answer), stream = it) } }
    })

    private val call = """<tool_call>{"name":"tap","arguments":{"a":"x"}}</tool_call>"""

    @Test fun `calls written as text`() = same(listOf(
        "a $call b", call, """<tool_call>[{"name":"tap","arguments":"{}"},{"name":"back"}]</tool_call>""", """<|tool_call|>{"name":"tap"}</|tool_call|>""", """<|tool_call|>{"name":"tap"}<|/tool_call|>""",
        "x <\uFF5CDSML\uFF5Cinvoke name=\"tap\">\n<\uFF5CDSML\uFF5Cparameter name=\"a\" string=\"true\">hi</\uFF5CDSML\uFF5Cparameter>\n<\uFF5CDSML\uFF5Cparameter name=\"n\" string=\"false\">3</\uFF5CDSML\uFF5Cparameter>\n</\uFF5CDSML\uFF5Cinvoke> y",
        "<|DSML|function_calls><|DSML|invoke name=\"back\"></|DSML|invoke></|DSML|function_calls>", "talk about <tool_call> tags", "end <tool_c", "bad <tool_call>nope</tool_call> z", """<tool_call>{"name":"tap"}""", """<tool_call>{"name":"pay"}</tool_call>""",
        "```\n$call\n```", "`$call`", "```\nx\n```\n$call", "a ` b $call", "text\n\n    $call", "```\nopen $call",
    ).flatMap { text ->
        listOf(listOf(tap, back), emptyList()).flatMap { tools ->
            listOf(Case("leak $text", Service.Chat, listOf(events(Service.Chat.said(text))), tools = tools), Case("leak thought $text", Service.Chat, listOf(json(chat("""{"reasoning_content":${quoted(text)},"content":"x"}"""))), tools = tools, stream = false))
        }
    })

    // Errors

    private val errorTexts = listOf(
        "slow down", "Quota exceeded, limit: 0", "limit: 60", "This model does not support tools", "tool use is not supported", "The model has not been activated", "You are not authorized to access this model", "Project does not have access to model m", "Model Not Exist", "model not found",
        "The model `m` does not exist", "m is not a valid model ID", "This model's maximum context length is 5 tokens", "prompt is too long: 5 tokens > 4 maximum", "The input token count (5) exceeds the maximum number of tokens allowed (4)", "exceeds the available context size", "tool name is too long",
        "context caching is off", "Your credit balance is too low", "API key not valid. Please pass a valid API key.", "Invalid reasoning_effort: x", "Country, region, or territory not supported", "upstream rejected", "x".repeat(300), "no such thing",
        "max_tokens is too large", "stream is not supported", "stream_options unknown", "parallel_tool_calls is unsupported", "tool_choice not permitted", "include is not supported: 'include'", "bound to a different conversation", "try again in 6.2s", "retry after 20 seconds", "try again in 500ms", "try again in 2m30s",
    )
    private val errorCodes = listOf("content_filter", "content_policy_violation", "insufficient_quota", "context_length_exceeded", "rate_limit_exceeded", "model_not_found", "server_error", "unsupported_country_region_territory", "subscription_sharing_usage_limit_exceeded", "subscription_sharing_user_not_eligible", "invalid_api_key")

    @Test fun `refused requests`() = same(Service.entries.flatMap { service ->
        errorTexts.flatMap { text -> listOf(400, 403, 429).map { it to """{"error":{"message":${quoted(text)}}}""" } } + errorCodes.flatMap { code -> listOf(400, 403, 413, 429).map { it to """{"error":{"message":"m","code":"$code"}}""" } } +
            listOf(401, 402, 404, 405, 408, 409, 413, 418, 422, 500, 502, 503, 504, 529).flatMap { listOf(it to """{"error":{"message":"m"}}""", it to "<html>x</html>", it to "") } +
            listOf(400 to """{"type":"error","error":{"type":"overloaded_error","message":"o"}}""", 400 to """{"error":"text"}""", 400 to """{"message":"root"}""", 400 to "plain", 400 to """{"error":{"message":"m","param":"service_tier"}}""")
    }.distinct().let { all -> Service.entries.flatMap { service -> all.map { (status, body) -> Case("$status $body", service, listOf(json(body, status)), single = true) } } })

    @Test fun `accounts of Responses`() = same(listOf(Options(plan = true), Options(account = "xAI"), Options(tier = OpenAiServiceTier.Fast)).flatMap { options ->
        errorCodes.map { 400 to """{"error":{"message":"m","code":"$it"}}""" }.plus(listOf(401, 403, 404, 429, 500).map { it to """{"error":{"message":"m"}}""" }).plus(400 to """{"error":{"message":"m","param":"service_tier"}}""")
            .map { (status, body) -> Case("$status $body plan=${options.plan} ${options.account} ${options.tier}", Service.Responses, listOf(json(body, status)), options = options) }
    })

    @Test fun `times to wait`() = same(listOf("3", "2.5", "0", "-1", "abc", "", "Tue, 14 Nov 2000 22:13:40 GMT").map { Case("wait '$it'", Service.Chat, listOf(json("{}", 429).setHeader("Retry-After", it))) })

    @Test fun `errors in a good answer`() = same(Service.entries.flatMap { service ->
        listOf("""{"type":"rate_limit_error","message":"x"}""", """{"type":"overloaded_error"}""", """{"type":"server_error"}""", """{"code":"content_filter","message":"x"}""", """{"message":"maximum context length is 5 tokens"}""", """{"message":"odd"}""", "\"text\"",
            """{"code":401,"message":"bad"}""", """{"code":"429","message":"bad"}""", """{"code":"insufficient_quota","message":"bad"}""", """{"code":503,"status":"UNAVAILABLE"}""").flatMap {
            listOf(Case("in stream $it", service, listOf(events(service.failure(it)))), Case("in reply $it", service, listOf(json("""{"error":$it}""")), stream = false))
        } + listOf("null", "{}").map { Case("empty error $it", service, listOf(events(service.said("fine").mapIndexed { n, e -> if (n == 0) """{"error":$it,""" + e.drop(1) else e }))) }
    })

    @Test fun `the second request after a refused field`() = same(Service.entries.flatMap { service ->
        listOf("max_tokens is unsupported", "stream is not supported", "stream_options unknown", "parallel_tool_calls is unsupported", "tool_choice not permitted", "Unknown parameter: 'include'", "reasoning.encrypted_content not supported", "bound to a different conversation").map {
            Case("again $it", service, listOf(json("""{"error":{"message":${quoted(it)}}}""", 400), json(service.whole("ok"))), single = true,
                messages = if (service == Service.Anthropic) hello + ai(Part.Thinking("T", SignedThought.signature(bench.server.url("/v1/messages").toString(), "SIG")), text("a")) + user(text("b")) else hello)
        }
    } + Case("lost calls", Service.Chat, listOf(json(chat("""{"content":""}""", "\"tool_calls\"")), events(Service.Chat.said("ok"))), stream = false))

    // Keys, backups, rules

    @Test fun `key pools`() = repeat(300) {
        var now = 0L
        val old = KeyPoolManager({ now }, 5_000)
        val new = KeyPool({ now }, 5_000)
        val texts = listOf("a,b,c", "a,b,c", "b;d", "[\"a\", 'c']", "", "x\ny\u4e2d,\u200Bz")
        val done = ArrayList<String>()
        // One for all: a shorter wait ended a longer one before.
        val wait = listOf(null, 0L, 1_000L, 9_000L).any1()
        repeat(25) {
            val free = List(12) { old.getActiveKey("p") }.toSet()
            val key = listOf("a", "b", "c", "d", "nobody").any1()
            val status = listOf(401, 402, 403, 429).any1()
            when (random.nextInt(8)) {
                0 -> texts.any1().let { done += "register $it"; old.register("p", it); new.register("p", it) }
                // A late "busy" made a wrong key good again before.
                1, 2 -> if (status != 429 || key !in old.rejected.value["p"].orEmpty()) { done += "rejected $key $status $wait"; old.markRejected("p", key, status, wait); new.markRejected("p", key, status, wait) }
                // One that comes while the key rests is of a request from before, and ended the rest too early.
                3 -> if (key in free || key in old.rejected.value["p"].orEmpty()) { done += "success $key"; old.recordSuccess("p", key); new.recordSuccess("p", key) }
                4 -> now += random.nextLong(6_000)
                5 -> if (chance(20)) { old.reset("p"); new.reset("p") }
                6 -> if (chance(20)) { old.reactivate("p"); new.reactivate("p") }
            }
            // Whose turn it is may differ, but not who is free.
            assertEquals("$done $now", List(12) { old.getActiveKey("p") }.toSet(), List(12) { new.getActiveKey("p") }.toSet())
            assertEquals("$done $now", old.rejected.value, new.rejected.value)
            assertEquals(old.keyCount("p"), new.keyCount("p"))
        }
    }

    private val everyError = listOf(
        ModelError.Auth(), ModelError.IllegalHeader("x"), ModelError.QuotaExceeded(), ModelError.RateLimited(5), ModelError.ContextTooLong(), ModelError.ModelNotFound(), ModelError.ModelNotAvailable("m", "", 403), ModelError.ModelNotAvailable("m", "", 429), ModelError.ModelNotAvailable("m", "", 400),
        ModelError.ToolsUnsupported(), ModelError.Network(), ModelError.Proxy(ProxyFailure.Unreachable), ModelError.Proxy(ProxyFailure.AuthFailed), ModelError.StreamCut(), ModelError.Server(400), ModelError.Server(408), ModelError.Server(429), ModelError.Server(500), ModelError.Server(529), ModelError.ContentRefused(),
        ModelError.ReasoningEffortRejected("x"), ModelError.ServiceTierRejected("x"), ModelError.ChatGptLimitReached(), ModelError.ChatGptNotEligible(), ModelError.AccountPlanNotAllowed("x"), ModelError.BadResponse("x"), ModelError.BadResponse("x", inStream = true), IllegalStateException("x"), RuntimeException(ModelError.Auth()),
    )

    @Test fun `what an error means`() {
        for (e in everyError) {
            assertEquals("$e", OldErrors.transient(e), ModelErrors.transient(e))
            assertEquals("$e", OldErrors.streamFault(e), ModelErrors.streamFault(e))
            assertEquals("$e", oldRejectionOf(e), keyRejectionOf(e))
        }
    }

    @Test fun `backups`() = runBlocking {
        repeat(300) {
            val fate = List(1 + random.nextInt(4)) { if (chance(80)) everyError.any1().let { e -> OldNewBench.write(e) to e } else null }
            suspend fun run(ask: suspend (List<Int>, suspend (Int) -> String) -> String): String {
                val asked = ArrayList<Int>()
                return runCatching { ask(fate.indices.toList()) { asked += it; fate[it]?.let { (_, e) -> throw e }; "ok $it" } }.fold({ it }, OldNewBench::write) + asked
            }
            assertEquals(run { m, f -> oldWithBackups(m, { "$it" }, null, run = f) }, run { m, f -> withBackups(m, { "$it" }, null, run = f) })
        }
    }

    @Test fun `typed keys`() = repeat(500) {
        val raw = (0..random.nextInt(8)).joinToString("") { listOf("a", " ", "\u200B", "\uFEFF", "\n", "\t", "\u4e2d", "~", ",", "\"").any1() }
        val old = ApiKeyText.accept(raw)
        val new = KeyText.accept(raw)
        assertEquals(raw, old.text to old.notice.name, new.text to new.notice.name)
        // A quote behind a character that nobody sees stayed in the key.
        val plain = KeyText.withoutInvisible(raw)
        assertEquals(raw, KeyPoolManager().parseKeys(plain), KeyPool().parseKeys(raw))
    }

    companion object {
        private val bench = OldNewBench()
        @JvmStatic @AfterClass fun close() = bench.close()
    }
}
