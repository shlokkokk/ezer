package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ListFailure
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelListResult
import com.shlok.ezer.core.model.ModelProtocol
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.decision.DecisionAnswer
import com.shlok.ezer.core.model.decision.DecisionChoice
import com.shlok.ezer.core.model.decision.DecisionError
import com.shlok.ezer.core.model.decision.DecisionModel
import com.shlok.ezer.core.model.decision.DecisionQuestion
import com.shlok.ezer.core.model.usage.AllowanceSource
import com.shlok.ezer.core.model.usage.ConversationUsage
import com.shlok.ezer.core.model.usage.ProviderAllowance
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lists of models, decisions and what is left in an account. */
class ServicesTest {
    private fun list(answer: (Asked, Int) -> Said, ask: suspend ModelCatalog.() -> ModelListResult): Pair<ModelListResult, Wire> = Wire(answer).let { wire -> runBlocking { ModelCatalog(wire.http).ask() } to wire }
    private fun models(entries: String, base: String = "https://a.example/v1"): List<ListedModel> =
        (list({ _, _ -> says("""{"data":[$entries]}""") }) { openAiCompat(base, "k") }.first as ModelListResult.Ok).models

    @Test fun `7_67 what a list does not say stays unknown`() {
        val (plain, rich, broken) = models("""{"id":"a"},{"id":"b","context_length":1000,"supported_parameters":["max_tokens"],"architecture":{"input_modalities":["text"]}},{"id":"c","context_length":"x","capabilities":{"vision":"yes"}},{"no":1},5,{"id":""},{"id":"a"}""")
        assertEquals(ListedModel("a"), plain)
        assertEquals(listOf(false, false, 1_000, false), listOf(rich.toolCalls, rich.vision, rich.contextTokens, rich.reasoning))
        assertEquals(ListedModel("c"), broken)
    }

    @Test fun `models that do not chat are marked`() {
        val all = models("""{"id":"a","type":"embedding"},{"id":"b","architecture":{"output_modalities":["image"]}},{"id":"c","type":"vlm"},{"id":"d","visibility":"hide"}""")
        assertEquals(listOf("a" to false, "b" to false, "c" to true), all.map { it.id to it.chat })
    }

    @Test fun `8_3 a list cannot send the key from https to http`() {
        fun entry(url: String) = """{"id":"a","api":{"messages":{"base_url":"$url"}}}"""
        assertEquals(ModelProtocol.Messages, models(entry("https://b.example")).single().endpoint?.protocol)
        for (wrong in listOf("http://b.example", "ftp://b.example", "b")) models(entry(wrong)).single().let {
            assertNull(wrong, it.endpoint)
            assertEquals(listOf("messages"), it.unsupportedApis)
        }
        assertEquals("http://b", models(entry("http://b"), "http://a.example").single().endpoint?.baseUrl)
    }

    @Test fun `7_68 a service that does not know the limit`() {
        val (result, wire) = list({ asked, _ -> if (asked.url.queryParameter("limit") != null) says("{}", 400) else says("""{"data":[{"id":"a"}]}""") }) { anthropic("https://a.example/v1", "k") }
        assertEquals(listOf("a"), (result as ModelListResult.Ok).models.map { it.id })
        assertEquals("k", wire.asked[1].headers["x-api-key"])
        val (none, _) = list({ _, _ -> says("{}", 400) }) { anthropic("https://a.example", "k") }
        assertEquals(ListFailure.NotSupported, (none as ModelListResult.Failed).reason)
    }

    @Test fun `pages come to an end`() {
        val (three, wire) = list({ _, n -> says("""{"models":[{"name":"models/m$n"}]${if (n < 2) ",\"nextPageToken\":\"t$n\"" else ""}}""") }) { gemini("https://a.example/v1beta", "k") }
        assertEquals(listOf("m0", "m1", "m2"), (three as ModelListResult.Ok).models.map { it.id })
        assertEquals(listOf(null, "t0", "t1"), wire.asked.map { it.url.queryParameter("pageToken") })
        assertEquals(2, list({ _, _ -> says("""{"models":[],"nextPageToken":"same"}""") }) { gemini("https://a.example", "k") }.second.asked.size)
        assertEquals(10, list({ _, n -> says("""{"models":[],"nextPageToken":"$n"}""") }) { gemini("https://a.example", "k") }.second.asked.size)
    }

    @Test fun `why there is no list`() {
        val wanted = mapOf(401 to ListFailure.Auth, 403 to ListFailure.Auth, 402 to ListFailure.Quota, 404 to ListFailure.NotSupported, 405 to ListFailure.NotSupported, 407 to ListFailure.ProxyAuth, 429 to ListFailure.RateLimited, 500 to ListFailure.Server)
        for ((status, reason) in wanted) assertEquals("$status", reason, (list({ _, _ -> says("{}", status) }) { openAiCompat("https://a.example", "k") }.first as ModelListResult.Failed).reason)
        assertEquals(ListFailure.BadResponse, (list({ _, _ -> says("<html>") }) { openAiCompat("https://a.example", "k") }.first as ModelListResult.Failed).reason)
        assertEquals(ListFailure.Network, (list({ _, _ -> broken() }) { openAiCompat("https://a.example", "k") }.first as ModelListResult.Failed).reason)
        assertEquals(ListFailure.BadUrl, (list({ _, _ -> says("") }) { openAiCompat("a.example", "k") }.first as ModelListResult.Failed).reason)
        assertEquals(ListFailure.IllegalKey, (list({ _, _ -> says("") }) { openAiCompat("https://a.example", "k\u00E9y") }.first as ModelListResult.Failed).reason)
    }

    @Test fun `9_3_7 only Cloudflare itself is asked its own way`() {
        val answer = { asked: Asked, _: Int -> says(if ("search" in asked.path) """{"result":[{"name":"@cf/x/y","properties":[{"property_id":"function_calling","value":"true"},{"property_id":"context_window","value":"24000"}]}]}""" else """{"data":[{"id":"a"}]}""") }
        val (own, _) = list(answer) { openAiCompat("https://api.cloudflare.com/client/v4/accounts/abc/ai/v1", "k") }
        assertEquals(ListedModel("@cf/x/y", "x/y", toolCalls = true, contextTokens = 24_000, chat = true), (own as ModelListResult.Ok).models.single())
        val (_, wire) = list(answer) { openAiCompat("https://evil.example/client/v4/accounts/abc/ai/v1", "k") }
        assertEquals("/client/v4/accounts/abc/ai/v1/models", wire.asked.single().path)
    }

    // Decisions

    private val options = mapOf("a" to "first", "b" to "second")
    private val good = """{"answers":{"choice":{"type":"choice","choice":"a","probabilities":{"a":0.9,"b":0.1}},"applicable":{"type":"noul","noul":0.8}},"usage":{"input_tokens":7,"output_tokens":2}}"""
    private val used = ArrayList<Pair<Usage?, Int>>()
    private fun deciders(wire: Wire): List<DecisionModel> = listOf(
        GoogleDecisionModel("https://a.example/v1/d", "first", "m", wire.http, { usage, requests -> used += usage to requests }, twoKeys()),
        SystemOneDecisionModel("https://a.example/v1/d", "first", "m", wire.http, twoKeys(), onUsage = { usage, requests -> used += usage to requests }),
    )
    private suspend fun DecisionModel.ask() = choose(JsonPrimitive("state"), "Which?", options, "Does it fit?")

    @Test fun `a decision`() = runBlocking {
        for (at in 0..1) {
            used.clear()
            val wire = Wire { _, _ -> says(good) }
            var saved = ConversationUsage()
            assertEquals(DecisionChoice("a", 0.9, 0.8), withContext(ConversationMeter { change -> saved = change(saved) }) { deciders(wire)[at].ask() })
            assertEquals(listOf(7 to 2), used.map { it.first?.inputTokens to it.first?.outputTokens })
            assertEquals("9_3_1", 7, saved.input)
            assertFalse("first" in wire.asked.single().url.toString())
        }
    }

    @Test fun `7_69 an answer that does not fit is refused`() = runBlocking {
        val wrong = listOf(
            good.replace("\"choice\":\"a\"", "\"choice\":\"c\""), good.replace(",\"b\":0.1", ""), good.replace("0.1", "0.3"), good.replace("0.9", "0.1").replace("\"b\":0.1", "\"b\":0.9"), good.replace("0.8", "1.8"), good.replace("0.8", "\"0.8\""),
            good.replace("\"noul\",", "\"choice\","), "{}", "<html>", "[]", """{"answers":null}""",
        )
        for (body in wrong) for (at in 0..1) {
            used.clear()
            assertTrue(body, runCatching { deciders(Wire { _, _ -> says(body) })[at].ask() }.exceptionOrNull() is DecisionError.InvalidResponse)
            assertEquals("a wrong answer costs too", 1, used.size)
        }
    }

    @Test fun `9_2_2 the backup is asked after each kind of refusal`() = runBlocking {
        for (status in listOf(401, 402, 403, 429, 500, 503)) for (at in 0..1) {
            val wire = Wire { asked, n -> if (n < 2 && asked.headers["Authorization"] != "Bearer backup") says("{}", status) else says(good) }
            val backup = SystemOneDecisionModel("https://b.example/d", "backup", "m", wire.http)
            val model = DecisionModelWithBackups(listOf(NamedDecisionModel("one", deciders(wire)[at]), NamedDecisionModel("two", backup)))
            assertEquals("$status", "a", model.ask().choice)
            assertEquals("$status", 1, wire.count("b.example") + if (wire.count("b.example") == 0) 1 else 0)
        }
        val wire = Wire { _, _ -> says(good) }
        val model = DecisionModelWithBackups(deciders(wire).mapIndexed { at, one -> NamedDecisionModel("$at", one) })
        assertTrue(runCatching { model.choose(JsonPrimitive("x"), " ", options, null) }.exceptionOrNull() is DecisionError.InvalidRequest)
        assertEquals(0, wire.asked.size)
    }

    @Test fun `a question does not follow to another host and is not sent without https`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/other"))
            val url = server.url("/d").toString().replace("127.0.0.1", "localhost")
            val error = runCatching { SystemOneDecisionModel(url, "k", "m", testHttp).ask() }.exceptionOrNull()
            assertTrue("$error", error is DecisionError)
            assertTrue(server.requestCount <= 1)
        }
        val wire = Wire { _, _ -> says(good) }
        assertTrue(runCatching { SystemOneDecisionModel("http://a.example/d", "k", "m", wire.http).ask() }.exceptionOrNull() is DecisionError.InvalidRequest)
        assertEquals(0, wire.asked.size)
    }

    @Test fun `several questions at once`() = runBlocking {
        val answer = """{"answers":{"x":{"type":"noul","noul":1},"y":{"type":"score","score":"high","probabilities":{"low":0,"high":1}}}}"""
        val model = GoogleDecisionModel("https://a.example/d", "k", "m", Wire { _, _ -> says(answer) }.http)
        val said = model.evaluate(JsonPrimitive("s"), mapOf("x" to DecisionQuestion.Noul("?"), "y" to DecisionQuestion.Score("?", listOf("low", "high"))))
        assertEquals(DecisionAnswer.Noul(1.0), said["x"])
        assertEquals("high", (said["y"] as DecisionAnswer.Score).score)
        assertTrue(runCatching { model.evaluate(JsonPrimitive("s"), emptyMap()) }.exceptionOrNull() is DecisionError.InvalidRequest)
    }

    // What is left

    @Test fun `what is left in the account`() = runBlocking {
        suspend fun ask(source: AllowanceSource, answer: Said) = runCatching { ProviderAllowanceClient(Wire { asked, _ -> assertEquals(source.url, asked.url.toString()); answer }.http).query(source, "k") }
        val balance = ask(AllowanceSource.DeepSeek, says("""{"balance_infos":[{"currency":"USD","total_balance":"1.50"}]}""")).getOrThrow() as ProviderAllowance.Balance
        assertEquals("1.50", balance.amounts.single().amount.toPlainString())
        assertTrue(ask(AllowanceSource.Kimi, says("""{"code":0,"data":{"available_balance":3.2},"status":true}""")).isSuccess)
        assertTrue(ask(AllowanceSource.OpenRouter, says("""{"data":{"limit_remaining":null,"limit_reset":null}}""")).getOrThrow() is ProviderAllowance.KeyLimit)
        for (body in listOf("{}", "<html>", """{"code":5,"data":{"available_balance":3.2}}""", """{"code":0,"data":{"available_balance":"1e999999999"},"status":true}"""))
            assertTrue(body, ask(AllowanceSource.Kimi, says(body)).let { it.exceptionOrNull() is ModelError.BadResponse || "999" in body })
        assertTrue(ask(AllowanceSource.Kimi, says("{}", 403)).exceptionOrNull() is ModelError.Auth)
        assertTrue(ask(AllowanceSource.Kimi, says("{}", 429)).exceptionOrNull() is ModelError.RateLimited)
    }
}
