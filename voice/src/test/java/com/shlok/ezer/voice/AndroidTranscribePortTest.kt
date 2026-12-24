package com.shlok.ezer.voice

import android.content.ContextWrapper
import com.shlok.ezer.core.model.ModelSwitches
import com.shlok.ezer.core.cap.transcribe.TranscribeError
import com.shlok.ezer.core.model.KeyLedger
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.voice.SpeechChoice
import com.shlok.ezer.voice.model.FakeVoiceProviderAccountSource
import com.shlok.ezer.voice.model.MemoryVoiceCatalogBackend
import com.shlok.ezer.voice.model.SttBinding
import com.shlok.ezer.voice.model.SttProtocol
import com.shlok.ezer.voice.model.SttSelectionController
import com.shlok.ezer.voice.model.VoiceAccount
import com.shlok.ezer.voice.model.VoiceCapability
import com.shlok.ezer.voice.model.VoiceCatalogStore
import com.shlok.ezer.voice.model.VoiceModel
import com.shlok.ezer.voice.model.VoiceModelRef
import com.shlok.ezer.voice.model.VoiceProviderAccountSource
import com.shlok.ezer.voice.model.VoiceService
import com.shlok.ezer.voice.model.voiceTestEnvironment
import com.shlok.ezer.voice.model.voiceTestProvider
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AndroidTranscribePortTest {
    private data class ProtocolCase(
        val protocol: SttProtocol,
        val kind: ProviderConfig.Kind,
        val expectedPath: String,
        val response: String,
    )

    @Test fun `file transcription sends only the explicitly selected batch protocol`() = runTest {
        val cases = listOf(
            ProtocolCase(SttProtocol.AudioTranscriptions, ProviderConfig.Kind.OpenAiCompat, "/v1/audio/transcriptions", """{"text":"hello"}"""),
            ProtocolCase(
                SttProtocol.ChatInputAudio,
                ProviderConfig.Kind.OpenAiCompat,
                "/v1/chat/completions",
                """{"choices":[{"message":{"content":"hello"}}]}""",
            ),
            ProtocolCase(
                SttProtocol.GeminiInline,
                ProviderConfig.Kind.Gemini,
                "/v1beta/models/gemini:generateContent",
                """{"candidates":[{"content":{"parts":[{"text":"hello"}]}}]}""",
            ),
        )
        cases.forEach { case ->
            val server = MockWebServer().apply { start() }
            try {
                server.enqueue(MockResponse().setResponseCode(200).setBody(case.response))
                val baseUrl = if (case.kind == ProviderConfig.Kind.Gemini) server.url("").toString().trimEnd('/')
                else server.url("/v1").toString().trimEnd('/')
                val provider = voiceTestProvider(baseUrl = baseUrl, kind = case.kind)
                val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
                catalog.upsertService(VoiceService("provider:p1", "Provider", VoiceAccount.ExistingProvider("p1")))
                val modelId = if (case.protocol == SttProtocol.GeminiInline) "gemini" else case.protocol.name
                catalog.upsertModel(VoiceModel("provider:p1", modelId, modelId, stt = SttBinding(case.protocol)))
                val ref = VoiceModelRef("provider:p1", modelId, VoiceCapability.STT)
                val controller = voiceTestEnvironment(catalog, FakeVoiceProviderAccountSource(provider)).stt
                val port = AndroidTranscribePort(
                    context = ContextWrapper(null),
                    conversationId = "conversation",
                    choice = null,
                    stt = controller,
                    readFile = { path ->
                        assertEquals("/workspace/audio.wav", path)
                        byteArrayOf(1, 2, 3)
                    },
                )

                controller.select(ref)
                assertEquals(case.protocol.name, 0, server.requestCount)
                val transcript = port.transcribe("/workspace/audio.wav", "en")

                assertEquals("hello", transcript.text)
                assertEquals("en", transcript.language)
                assertEquals(case.protocol.name, case.expectedPath, server.takeRequest().path)
                assertEquals(case.protocol.name, 1, server.requestCount)
            } finally {
                server.shutdown()
            }
        }
    }

    @Test fun `late batch selection changes use the new binding without protocol rotation`() = runTest {
        val server = MockWebServer().apply { start() }
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":"new"}}]}"""))
            val provider = voiceTestProvider(baseUrl = server.url("/v1").toString().trimEnd('/'))
            val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
            catalog.upsertService(VoiceService("provider:p1", "Provider", VoiceAccount.ExistingProvider("p1")))
            catalog.upsertModel(VoiceModel("provider:p1", "batch", "Batch", stt = SttBinding(SttProtocol.AudioTranscriptions)))
            catalog.upsertModel(VoiceModel("provider:p1", "chat", "Chat", stt = SttBinding(SttProtocol.ChatInputAudio)))
            val audioRef = VoiceModelRef("provider:p1", "batch", VoiceCapability.STT)
            val chatRef = VoiceModelRef("provider:p1", "chat", VoiceCapability.STT)
            val controller = voiceTestEnvironment(catalog, FakeVoiceProviderAccountSource(provider)).stt
            controller.select(audioRef)
            val port = AndroidTranscribePort(
                ContextWrapper(null), "conversation", null, controller,
                readFile = { byteArrayOf(1, 2, 3) },
            )

            controller.select(chatRef)
            assertEquals(0, server.requestCount)
            assertEquals("new", port.transcribe("/workspace/audio.wav", null).text)

            assertEquals("/v1/chat/completions", server.takeRequest().path)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test fun `migrated file transcription rotates pooled keys on rejection`() = runTest {
        val server = MockWebServer().apply { start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text":"hello"}"""))
            val saved = voiceTestProvider(baseUrl = server.url("/v1").toString().trimEnd('/'))
            val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
            catalog.upsertService(VoiceService("provider:p1", "Provider", VoiceAccount.ExistingProvider("p1")))
            catalog.upsertModel(VoiceModel("provider:p1", "batch", "Batch", stt = SttBinding(SttProtocol.AudioTranscriptions)))
            val ref = VoiceModelRef("provider:p1", "batch", VoiceCapability.STT)
            val keys = mutableListOf("k1", "k2")
            val source = object : VoiceProviderAccountSource {
                override fun provider(id: String): Provider = saved
                override fun activeApiKey(id: String): String? = keys.firstOrNull()
                override fun hasKey(id: String): Boolean = true
                override fun keyRevision(id: String): Long = 0L
                override fun headers(provider: Provider): Map<String, String> = mapOf("User-Agent" to "Ezer/test")
                override fun keyCount(id: String): Int = keys.size
                override fun keyLedger(id: String) = KeyLedger { key, _, _ -> keys.remove(key) }
            }
            val controller = voiceTestEnvironment(catalog, source).stt
            controller.select(ref)
            val port = AndroidTranscribePort(
                ContextWrapper(null), "conversation", null, controller,
                readFile = { byteArrayOf(1, 2, 3) },
            )

            assertEquals("hello", port.transcribe("/workspace/audio.wav", "en").text)

            assertEquals(
                listOf("Bearer k1", "Bearer k2"),
                (1..2).map { server.takeRequest().getHeader("Authorization") },
            )
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    /** Two batch models and a streaming one at one server. */
    private fun withThreeModels(server: MockWebServer, chosen: String, backups: List<String>, test: suspend (AndroidTranscribePort, ModelSwitches) -> Unit) {
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.upsertService(VoiceService("provider:p1", "Provider", VoiceAccount.ExistingProvider("p1")))
        catalog.upsertModel(VoiceModel("provider:p1", "first", "First", stt = SttBinding(SttProtocol.AudioTranscriptions)))
        catalog.upsertModel(VoiceModel("provider:p1", "second", "Second", stt = SttBinding(SttProtocol.AudioTranscriptions)))
        catalog.upsertModel(VoiceModel("provider:p1", "upload", "Upload", stt = SttBinding(SttProtocol.DeepgramUpload)))
        val source = FakeVoiceProviderAccountSource(voiceTestProvider(baseUrl = server.url("/v1").toString().trimEnd('/')))
        val controller = voiceTestEnvironment(catalog, source).stt
        fun ref(id: String) = VoiceModelRef("provider:p1", id, VoiceCapability.STT)
        controller.select(ref(chosen))
        backups.forEachIndexed { i, id -> catalog.setFallback(VoiceCapability.STT, i, ref(id)) }
        val switches = ModelSwitches()
        val port = AndroidTranscribePort(ContextWrapper(null), "conversation", null, controller, switches, readFile = { byteArrayOf(1, 2, 3) })
        kotlinx.coroutines.runBlocking { test(port, switches) }
    }

    @Test fun `a failing model hands the file to its backup and says so`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503).setBody("{}"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text":"hello"}"""))
            withThreeModels(server, "first", listOf("second")) { port, switches ->
                assertEquals("hello", port.transcribe("/workspace/audio.wav", "en").text)
                assertEquals(emptyList<Any>(), switches.now.value)
            }
            assertEquals(true, server.takeRequest().body.readUtf8().contains("first"))
            assertEquals(true, server.takeRequest().body.readUtf8().contains("second"))
        }
    }

    @Test fun `a model that cannot read files passes the file to a backup that can`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text":"hello"}"""))
            withThreeModels(server, "upload", listOf("second")) { port, _ ->
                assertEquals("hello", port.transcribe("/workspace/audio.wav", null).text)
            }
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun `without a backup the error of the model stays`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503).setBody("{}"))
            withThreeModels(server, "first", emptyList()) { port, _ ->
                assertThrows(com.shlok.ezer.core.model.ModelError.Server::class.java) {
                    kotlinx.coroutines.runBlocking { port.transcribe("/workspace/audio.wav", null) }
                }
            }
        }
    }

    @Test fun `system streaming auto and off never expose file transcription`() = runTest {
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.upsertService(VoiceService("funasr", "Fun-ASR", VoiceAccount.None))
        catalog.upsertModel(VoiceModel(
            "funasr", "streaming", "Streaming",
            stt = SttBinding(SttProtocol.FunAsrStreaming, endpoint = "ws://localhost:10095"),
        ))
        val streamingRef = VoiceModelRef("funasr", "streaming", VoiceCapability.STT)
        val controller = voiceTestEnvironment(catalog).stt
        var reads = 0
        val port = AndroidTranscribePort(
            ContextWrapper(null), "conversation", null, controller,
            readFile = { reads++; byteArrayOf(1) },
        )
        val selections = listOf(
            SpeechChoice.System to SttSelectionController.SYSTEM_STT_REF,
            null to streamingRef,
        )

        selections.forEach { (legacy, ref) ->
            if (legacy != null) controller.select(legacy) else controller.select(ref)
            assertThrows(TranscribeError.Unsupported::class.java) {
                kotlinx.coroutines.runBlocking { port.transcribe("/workspace/audio.wav", null) }
            }
        }
        controller.select(SpeechChoice.Auto)
        assertThrows(TranscribeError.Unsupported::class.java) {
            kotlinx.coroutines.runBlocking { port.transcribe("/workspace/audio.wav", null) }
        }
        controller.select(SpeechChoice.Off)
        assertThrows(TranscribeError.Unsupported::class.java) {
            kotlinx.coroutines.runBlocking { port.transcribe("/workspace/audio.wav", null) }
        }
        assertEquals(0, reads)
    }
}
