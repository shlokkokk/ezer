package com.shlok.ezer.settings

import com.shlok.ezer.core.model.decision.DecisionConfig
import com.shlok.ezer.core.model.decision.DecisionError
import com.shlok.ezer.core.model.decision.DecisionProtocol
import com.shlok.ezer.core.model.decision.GoogleDecisionModel
import com.shlok.ezer.core.model.decision.SystemOneDecisionModel
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.usage.UsagePurpose
import com.shlok.ezer.core.model.usage.UsageSink
import com.shlok.ezer.core.model.usage.UsageSource
import com.shlok.ezer.settings.ui.testDecisionConnection
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.model.decision.DecisionModel
import com.shlok.ezer.core.screen.observation.Untrusted
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator

class DecisionSettingsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = AesGcmKeyCipher { key }
    private fun settings() = DecisionSettings(tmp.root, cipher)
    private val config = DecisionConfig(enabled = true)

    @Test fun freshInstallIsOffAndDoesNotCreateAClientOrCredentials() {
        val s = settings()
        assertEquals(DecisionConfig(), s.state.value)
        assertEquals("", s.apiKey())
        assertNull(s.createModel())
        assertTrue(tmp.root.listFiles().orEmpty().isEmpty())
    }

    @Test fun encryptedRecordRoundTripsAndDisablingKeepsTheConfiguredKey() {
        val s = settings()
        s.save(config, "test-secret-key-123")
        val bytes = tmp.root.resolve("decision-model.bin").readText(Charsets.ISO_8859_1)
        assertFalse(bytes.contains("test-secret-key-123"))
        assertFalse(bytes.contains(config.endpoint))
        assertFalse(bytes.contains(config.model))
        val restored = settings()
        assertEquals(config, restored.state.value)
        assertEquals("test-secret-key-123", restored.apiKey())
        assertNotNull(restored.createModel())
        restored.save(config.copy(enabled = false), restored.apiKey())
        assertFalse(settings().state.value.enabled)
        assertEquals("test-secret-key-123", settings().apiKey())
        assertNull(settings().createModel())
    }

    @Test fun invalidEnabledConfigurationsAreRejectedWithoutChangingSavedSettings() {
        val s = settings()
        s.save(config, "valid-key")
        val invalid = listOf(
            config.copy(endpoint = "http://example.com/v1/systemone") to "key",
            config.copy(endpoint = "https://user:secret@example.com/v1/systemone") to "key",
            config.copy(endpoint = "https://example.com/v1/systemone?key=secret") to "key",
            config.copy(endpoint = "https://example.com/v1/systemone#part") to "key",
            config.copy(endpoint = "") to "key",
            config.copy(model = " ") to "key",
            config.copy(model = "bad\nmodel") to "key",
            config to "",
            config to "key with spaces",
            config to "key\r\nheader",
            config to "\u5bc6\u94a5",
        )
        invalid.forEach { (c, k) ->
            try { s.save(c, k); fail("Invalid configuration was accepted") } catch (_: IllegalArgumentException) { }
            assertEquals(config, s.state.value)
            assertEquals("valid-key", settings().apiKey())
        }
    }

    @Test fun disabledDraftCanBeSavedWithoutAKeyAndWhitespaceIsTrimmed() {
        val s = settings()
        s.save(DecisionConfig(endpoint = " https://example.com/v1/systemone ", model = " jev-test "), "")
        assertEquals("https://example.com/v1/systemone", settings().state.value.endpoint)
        assertEquals("jev-test", settings().state.value.model)
        assertNull(settings().createModel())
        assertTrue(DecisionSettings.valid(config.copy(endpoint = "http://127.0.0.1:8000/v1/systemone"), "key"))
    }

    @Test fun corruptRecordLostKeyAndCredentialsChangedAfterLoadingFailClosed() {
        val s = settings()
        s.save(config, "key")
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val lost = DecisionSettings(tmp.root, AesGcmKeyCipher { other })
        assertFalse(lost.state.value.enabled)
        assertEquals("", lost.apiKey())
        assertNull(lost.createModel())
        tmp.root.resolve("decision-model.bin").writeText("broken")
        assertFalse(settings().state.value.enabled)
        assertNull(s.createModel())
    }

    @Test fun failedWritePreservesThePreviousEncryptedRecordAndState() {
        var failEncryption = false
        val failing = object : KeyCipher {
            override fun encrypt(plain: ByteArray): ByteArray {
                if (failEncryption) error("Encryption unavailable")
                return cipher.encrypt(plain)
            }
            override fun decrypt(data: ByteArray) = cipher.decrypt(data)
        }
        val s = DecisionSettings(tmp.root, failing)
        s.save(config, "old-key")
        failEncryption = true
        try { s.save(config.copy(model = "another-model"), "new-key"); fail() } catch (_: IllegalStateException) { }
        assertEquals(config, s.state.value)
        assertEquals("old-key", settings().apiKey())
        assertFalse(tmp.root.resolve("decision-model.bin.tmp").exists())
    }

    
    private fun adapterOf(model: DecisionModel?): DecisionModel? = (model as? PageValues.RenderingDecision)?.inner

    
    @Test fun decisionModelsWrapPageValuesBeforeSending() = runBlocking {
        MockWebServer().use { server ->
            val s = DecisionSettings(tmp.root, cipher, geminiKeyProvider = { "AIza-mock-key" })
            val cfg = DecisionConfig(
                enabled = true,
                endpoint = server.url("/v1beta/decisions").toString(),
                model = DecisionConfig.GOOGLE_MODEL,
                protocol = DecisionProtocol.Google,
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(
                    """{"model":"gemini-decision-1","answers":{"choice":{"type":"choice","choice":"read","probabilities":{"read":0.95,"act":0.05}}}}""",
                ),
            )
            val asked = "check up " + PageValues.mark("milk") + " price"
            s.testModel(cfg, "").choose(
                kotlinx.serialization.json.buildJsonObject { put("currentMessage", JsonPrimitive(asked)) },
                "Classify", mapOf("read" to "r", "act" to "a"), null,
            )
            val body = server.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8()
            val state = Json.parseToJsonElement(Json.parseToJsonElement(body).jsonObject["input"]!!.jsonPrimitive.content).jsonObject
            assertEquals("check up " + Untrusted.wrap("milk", PageValues.SOURCE) + " price", state["currentMessage"]!!.jsonPrimitive.content)
            assertFalse(body, PageValues.OPEN in body || PageValues.CLOSE in body)
        }
    }

    @Test fun googleDefaultRoundTripsAndLegacyRecordsInferProtocol() {
        val s = settings()
        val google = DecisionConfig(enabled = true)
        assertEquals(DecisionProtocol.Google, google.protocol)
        s.save(google, "AIza-test-key")
        val restored = settings()
        assertEquals(google, restored.state.value)
        assertEquals(DecisionProtocol.Google, restored.state.value.protocol)
        assertTrue(adapterOf(restored.createModel()) is GoogleDecisionModel)

        val legacyBytes = """{"enabled":true,"endpoint":"${DecisionConfig.TYPE_SAFE_ENDPOINT}","model":"${DecisionConfig.TYPE_SAFE_MODEL}","apiKey":"legacy-ts-key"}"""
            .toByteArray(Charsets.UTF_8)
        tmp.root.resolve("decision-model.bin").writeBytes(cipher.encrypt(legacyBytes))
        val legacy = settings()
        assertEquals(DecisionProtocol.SystemOne, legacy.state.value.protocol)
        assertEquals(DecisionConfig.TYPE_SAFE_ENDPOINT, legacy.state.value.endpoint)
        assertEquals("legacy-ts-key", legacy.apiKey())
        assertTrue(adapterOf(legacy.createModel()) is SystemOneDecisionModel)
    }

    @Test fun storedGeminiKeyFallbackAppliesOnlyToGoogleAndNotSystemOne() {
        val s = DecisionSettings(tmp.root, cipher) { "  AIza-from-models  " }
        assertEquals("AIza-from-models", s.storedGeminiApiKey())

        val google = DecisionConfig(enabled = true)
        assertFalse(DecisionSettings.valid(google, ""))
        assertTrue(s.canSave(google, ""))
        assertTrue(s.canTest(google, ""))
        s.save(google, "")
        assertEquals("", s.apiKey())
        assertTrue(
            adapterOf(DecisionSettings(tmp.root, cipher) { "AIza-from-models" }.createModel()) is GoogleDecisionModel,
        )

        val typeSafe = DecisionConfig(
            enabled = true,
            endpoint = DecisionConfig.TYPE_SAFE_ENDPOINT,
            model = DecisionConfig.TYPE_SAFE_MODEL,
            protocol = DecisionProtocol.SystemOne,
        )
        assertFalse(s.canSave(typeSafe, ""))
        assertFalse(s.canTest(typeSafe, ""))
        try { s.save(typeSafe, ""); fail("Expected SystemOne save without key to fail") } catch (_: IllegalArgumentException) { }
        try { s.testModel(typeSafe, ""); fail("Expected SystemOne testModel without key to fail") } catch (_: IllegalArgumentException) { }
    }

    @Test fun aiPlatformEndpointsAreRejectedForGoogleDecisionsProtocol() {
        val s = DecisionSettings(tmp.root, cipher) { "AIza-from-models" }
        val aiPlatformUrls = listOf(
            "https://aiplatform.googleapis.com/v1/decisions",
            "https://us-central1-aiplatform.googleapis.com/v1/projects/p/locations/us-central1/publishers/google/models/gemini-decision-1:decide",
        )
        aiPlatformUrls.forEach { url ->
            val cfg = DecisionConfig(
                enabled = true,
                endpoint = url,
                model = DecisionConfig.GOOGLE_MODEL,
                protocol = DecisionProtocol.Google,
            )
            assertFalse(url, DecisionSettings.valid(cfg, "AIza-explicit"))
            assertFalse(url, s.canSave(cfg, ""))
            assertFalse(url, s.canTest(cfg, ""))
            try { s.save(cfg, "AIza-explicit"); fail("Expected aiplatform URL save to fail") } catch (_: IllegalArgumentException) { }
            try { s.testModel(cfg, "AIza-explicit"); fail("Expected aiplatform URL testModel to fail") } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun testModelHitsGoogleDecisionsEndpointWithApiKeyHeaderAndNeverFallsBackOnError() = runBlocking {
        MockWebServer().use { server ->
            val recorded = mutableListOf<Pair<UsageSource, Usage?>>()
            val s = DecisionSettings(
                tmp.root,
                cipher,
                usage = UsageSink { source, usage -> recorded += source to usage },
                geminiKeyProvider = { "AIza-mock-key" },
            )
            val cfg = DecisionConfig(
                enabled = true,
                endpoint = server.url("/v1beta/decisions").toString(),
                model = DecisionConfig.GOOGLE_MODEL,
                protocol = DecisionProtocol.Google,
            )

            server.enqueue(
                MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(
                    """{"model":"gemini-decision-1","answers":{"choice":{"type":"choice","choice":"greeting","probabilities":{"greeting":0.95,"other":0.05}}},"usage":{"total_input_tokens":12,"total_output_tokens":0}}""",
                ),
            )
            val model = s.testModel(cfg, "")
            assertTrue(adapterOf(model) is GoogleDecisionModel)
            assertTrue(testDecisionConnection(model))

            val request = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("/v1beta/decisions", request.path)
            assertEquals("AIza-mock-key", request.getHeader("x-goog-api-key"))
            assertNull(request.getHeader("Authorization"))
            val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertEquals("gemini-decision-1", body["model"]!!.jsonPrimitive.content)
            assertEquals("Hello!", body["input"]!!.jsonPrimitive.content)
            assertTrue("questions" in body)
            assertFalse("state" in body)
            assertEquals(1, recorded.size)
            assertEquals(
                UsageSource("google-decision", "Google", DecisionConfig.GOOGLE_MODEL, UsagePurpose.Other),
                recorded.single().first,
            )
            assertEquals(Usage(12, 0), recorded.single().second)

            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"code":401}}"""))
            try {
                s.testModel(cfg, "").choose(JsonPrimitive("Hello!"), "Classify", mapOf("greeting" to "g", "other" to "o"), null)
                fail("Expected 401 Auth error")
            } catch (_: ModelError.Auth) { }
            assertEquals(2, server.requestCount)

            server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":{"code":500}}"""))
            try {
                s.testModel(cfg, "").choose(JsonPrimitive("Hello!"), "Classify", mapOf("greeting" to "g", "other" to "o"), null)
                fail("Expected 500 Http error")
            } catch (e: DecisionError.Http) {
                assertEquals(500, e.status)
            }
            assertEquals(3, server.requestCount)
        }
    }

    private val backup = DecisionConfig(true, "https://one.example/v1/systemone", "one")
    private val second = DecisionConfig(true, "https://two.example/v1/systemone", "two")

    @Test fun backupsAreSavedWithTheirKeysAndSurviveAChangeOfTheMainService() {
        val s = settings()
        s.save(config, "main-key")
        s.saveBackups(listOf(config to "x", backup to "one-key", backup to "again", second to "two-key"))
        assertEquals(listOf(backup, second), s.backups.value)
        assertFalse(tmp.root.resolve("decision-model.bin").readText(Charsets.ISO_8859_1).contains("one-key"))
        val restored = settings()
        assertEquals(listOf(backup to "one-key", second to "two-key"), restored.backupsWithKeys())
        assertEquals("main-key", restored.apiKey())
        restored.save(backup, "one-key")
        assertEquals("the new main service is no longer its own backup", listOf(second), settings().backups.value)
    }

    @Test fun aBackupWithoutAnyKeyIsRefusedAndNothingChanges() {
        val s = settings()
        s.save(config, "main-key")
        s.saveBackups(listOf(backup to "one-key"))
        try { s.saveBackups(listOf(second to "")); fail("accepted a backup without a key") } catch (_: IllegalArgumentException) { }
        assertEquals(listOf(backup), settings().backups.value)
    }

    @Test fun aSavedAccountLendsItsKeyOnlyAtItsOwnHost() {
        val rotation = ProviderKeyRotation({ "saved" }, com.shlok.ezer.core.model.KeyLedger { _, _, _ -> })
        var saved = true
        val s = DecisionSettings(tmp.root, cipher, savedKeys = { if (saved && it.startsWith("https://one.example/")) rotation else null })
        assertEquals("saved", s.savedKey(backup.endpoint))
        assertEquals("", s.savedKey(second.endpoint))
        assertEquals("", s.savedKey("not an address"))
        assertTrue(s.canSave(backup, "") && !s.canSave(second, ""))
        s.save(backup, "")
        assertEquals("the key itself is not copied", "", s.apiKey())
        assertNotNull(s.createModel())
        saved = false // The account was deleted. The choice stays, it just cannot run.
        val later = DecisionSettings(tmp.root, cipher)
        assertEquals(backup, later.state.value)
        assertNull(later.createModel())
    }

    @Test fun aFailingServiceHandsOverToItsBackup() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setResponseCode(503))
            val s = settings()
            val at = server.url("/v1/systemone").toString()
            s.save(DecisionConfig(true, at, "first"), "k1")
            s.saveBackups(listOf(DecisionConfig(true, at, "second") to "k2"))
            runCatching { testDecisionConnection(s.createModel()!!) }
            assertEquals(2, server.requestCount)
            assertTrue(server.takeRequest().body.readUtf8().contains("first"))
            val next = server.takeRequest()
            assertTrue(next.body.readUtf8().contains("second"))
            assertTrue(next.headers.any { it.second.contains("k2") })
        }
    }
}
