package com.shlok.ezer.settings

import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.KeyPoolManager
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.decision.DecisionConfig
import com.shlok.ezer.core.model.decision.DecisionProtocol
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator

class KeyPoolSingleKeyTest {
    @get:Rule val tmp = TemporaryFolder()

    private val aes = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    
    private val WAV = buildString {
        append("RIFF")
        append(0x2C.toChar()); append(0x00.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append("WAVEfmt ")
        append(0x10.toChar()); append(0x00.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append(0x01.toChar()); append(0x00.toChar()); append(0x01.toChar()); append(0x00.toChar())
        append(0xC0.toChar()); append(0x5D.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append(0x80.toChar()); append(0xBB.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append(0x02.toChar()); append(0x00.toChar()); append(0x10.toChar()); append(0x00.toChar())
        append("data")
        append(0x04.toChar()); append(0x00.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append(0x01.toChar()); append(0x00.toChar()); append(0x02.toChar()); append(0x00.toChar())
    }.toByteArray(Charsets.ISO_8859_1)
    private val none = com.shlok.ezer.core.model.Capabilities(
        toolCalls = false, vision = false, contextTokens = 64_000, reasoning = false,
    )

    
    private fun store() = ProviderStore(tmp.newFolder(), AesGcmKeyCipher { aes }, userAgent = "Ezer/1.2.3")

    private fun connected(
        s: ProviderStore, name: String, kind: ProviderConfig.Kind, baseUrl: String, keys: String,
        models: List<ListedModel> = emptyList(),
    ): Provider {
        val p = s.connect(name, kind, baseUrl, keys, models)
        KeyPoolManager.shared.reset(p.id)
        return p
    }

    
    @Test fun keyRotationHandsOutOnePooledKeyAtATime() {
        val s = store()
        val p = connected(s, "P", ProviderConfig.Kind.OpenAiCompat, "https://p.test/v1", "k1, k2\nk3")
        val pool = s.keyRotation(p.id)!!

        val handed = (1..6).map { pool.nextKey() }
        assertEquals(setOf("k1", "k2", "k3"), handed.toSet())
        assertFalse(handed.any { ',' in it!! || '\n' in it })

        pool.keyLedger.rejected("k1", null, 401)
        pool.keyLedger.rejected("k2", 60_000L, 429)
        assertEquals("k3", pool.nextKey())
        assertEquals(setOf("k3"), (1..4).mapNotNull { KeyPoolManager.shared.getActiveKey(p.id) }.toSet())
    }

    @Test fun keyRotationIsNullWithoutAStoredKey() {
        val s = store()
        val p = connected(s, "P", ProviderConfig.Kind.OpenAiCompat, "https://p.test/v1", "")
        assertNull(s.keyRotation(p.id))
    }

    
    @Test fun providerBackedModelsNeverPutTheJoinedKeyListOnTheWire() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            val s = store()
            val p = connected(s, "P", ProviderConfig.Kind.OpenAiCompat, server.url("/v1").toString().trimEnd('/'), "k1, k2")
            val png = java.util.Base64.getEncoder().encodeToString(java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
            ))

            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"data":[{"b64_json":"$png"}]}"""))
            s.imageModel(ImageChoice(p.id, "image-model", ImageProtocol.OpenAiImages), ImageCapabilities(true))!!
                .generate(com.shlok.ezer.core.model.ImageRequest("a cat"))
            val imageKey = server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("Authorization")
            assertTrue(imageKey, imageKey in listOf("Bearer k1", "Bearer k2"))

            server.enqueue(MockResponse().setHeader("Content-Type", "audio/wav").setBody(Buffer().write(WAV)))
            s.ttsModel(VoiceChoice(p.id, "tts-1", TtsProtocol.OpenAiSpeech), TtsCapabilities(voices = setOf("alloy")))!!
                .synthesize(com.shlok.ezer.core.model.TtsRequest("hi", "alloy"))
            val ttsKey = server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("Authorization")
            assertTrue(ttsKey, ttsKey in listOf("Bearer k1", "Bearer k2"))
        } finally { server.shutdown() }
    }

    
    @Test fun singleKeySitesNeverReturnTheJoinedKeyList() {
        val s = store()
        val p = connected(s, "Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
            "AIza-1,AIza-2", listOf(ListedModel("gemini-2.5-flash")))
        assertTrue(s.use(ModelRole.Main, p.id, "gemini-2.5-flash", none))

        assertEquals("AIza-1", s.geminiDeveloperApiKey())
        val revision = s.providerKeyRevisions.value.getValue(p.id)
        assertEquals("AIza-1", s.allowanceKey(s.provider(p.id)!!, revision))
        assertEquals(listOf("AIza-1", "AIza-2"), s.providerKeys(p.id))
    }

    
    @Test fun groundingSearchSendsOneKeyAndRotatesOnRejection() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            val s = store()
            val base = server.url("/").toString().trimEnd('/')
            val p = connected(s, "Gemini", ProviderConfig.Kind.Gemini, base, "gk1,gk2", listOf(ListedModel("gemini-2.5-flash")))
            assertTrue(s.use(ModelRole.Main, p.id, "gemini-2.5-flash", none))

            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"text":"Sunny."}]},"groundingMetadata":{"groundingChunks":[{"web":{"uri":"https://example.com/wx","title":"Tokyo"}}]}}]}""",
            ))

            val search = s.googleGroundingSearch()
            assertNotNull("search grounding was not built", search)
            val result = search!!.search("tokyo weather", 3)

            assertTrue("expected success,actual $result", result is com.shlok.ezer.core.search.WebSearchResult.Success)
            val sent = (1..2).map { server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("x-goog-api-key") }
            assertTrue("the whole joined string showed up in the request header:$sent", sent.all { it == "gk1" || it == "gk2" })
            assertEquals("both requests used the same:$sent", 2, sent.distinct().size)
            assertEquals(1, (1..4).mapNotNull { KeyPoolManager.shared.getActiveKey(p.id) }.toSet().size)
        } finally { server.shutdown() }
    }

    
    @Test fun decisionModelBorrowsOneKeyFromTheGeminiPool() {
        val s = store()
        val p = connected(s, "Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
            "AIza-1,AIza-2", listOf(ListedModel("gemini-2.5-flash")))
        assertTrue(s.use(ModelRole.Main, p.id, "gemini-2.5-flash", none))

        val pool = s.geminiDeveloperKeyRotation()!!
        assertEquals(setOf("AIza-1", "AIza-2"), (1..4).map { pool.nextKey() }.toSet())
    }

    
    @Test fun decisionModelSendsOneExplicitKeyAndRotatesOnRejection() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            val s = DecisionSettings(tmp.newFolder(), AesGcmKeyCipher { aes })
            val cfg = DecisionConfig(
                enabled = true,
                endpoint = server.url("/v1beta/decisions").toString(),
                model = DecisionConfig.GOOGLE_MODEL,
                protocol = DecisionProtocol.Google,
            )
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"code":401}}"""))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"model":"gemini-decision-1","answers":{"choice":{"type":"choice","choice":"a","probabilities":{"a":0.9,"b":0.1}}}}""",
            ))

            s.testModel(cfg, "AIza-e1,AIza-e2").choose(JsonPrimitive("hi"), "Pick", mapOf("a" to "A", "b" to "B"), null)

            val sent = (1..2).map { server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("x-goog-api-key") }
            assertTrue("the whole joined string showed up in the request header:$sent", sent.all { it == "AIza-e1" || it == "AIza-e2" })
            assertEquals("both requests used the same:$sent", 2, sent.distinct().size)
        } finally { server.shutdown() }
    }
}
