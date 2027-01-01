package com.shlok.ezer.voice

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TranscriberTest {
    private val server = MockWebServer().apply { start() }
    private val t = Transcriber(OkHttpClient())

    @After fun stop() = server.shutdown()

    private fun provider(kind: ProviderConfig.Kind, suffix: String) =
        Provider("p", "P", kind, server.url(suffix).toString().trimEnd('/'))

    private val wav = Wav.silence(100)

    
    @Test fun transcriptionHonorsNoTtsMarkingOrNameFilter() = runBlocking {
        val p = provider(ProviderConfig.Kind.OpenAiCompat, "/v1").copy(ttsModels = setOf("custom"))
        server.enqueue(MockResponse().setBody("""{"text":"recognized successfully"}"""))
        val out = t.transcribe(p, null, "custom", TranscribeMethod.AudioTranscriptions, wav, null)
        assertEquals("recognized successfully", out)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun audioTranscriptionsSendsMultipart() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"text":"hello"}"""))
        val out = t.transcribe(provider(ProviderConfig.Kind.OpenAiCompat, "/v1"), "k", "whisper-1", TranscribeMethod.AudioTranscriptions, wav, "zh")
        val r = server.takeRequest()
        assertEquals("/v1/audio/transcriptions", r.path)
        assertEquals("Bearer k", r.getHeader("Authorization"))
        val body = r.body.readUtf8()
        assertTrue(body.contains("name=\"model\""))
        assertTrue(body.contains("whisper-1"))
        assertTrue(body.contains("name=\"language\""))
        assertEquals("hello", out)
    }

    /** Groq and OpenAI tell for each part how likely it is that nobody spoke. Other servers may not know the question. */
    @Test
    fun partsInWhichNobodySpokeAreLeftOut() = runBlocking {
        val p = provider(ProviderConfig.Kind.OpenAiCompat, "/v1")
        fun part(text: String, silence: Double, sure: Double) = """{"text":"$text","no_speech_prob":$silence,"avg_logprob":$sure}"""
        suspend fun heard(vararg parts: String): String {
            server.enqueue(MockResponse().setBody("""{"text":"all of it","segments":[${parts.joinToString(",")}]}"""))
            return t.transcribe(p, "k", "whisper-large-v3", TranscribeMethod.AudioTranscriptions, wav, "en", live = true)
        }
        assertEquals("all of it", heard(part(" Send hello", 0.01, -0.2)))
        assertEquals("Send hello", heard(part(" Send hello", 0.01, -0.2), part(" Thank you.", 0.9, -0.3)))
        assertEquals("", heard(part(" Thank you.", 0.9, -0.3)))
        assertEquals("said and heard well", "all of it", heard(part(" Thank you.", 0.1, -0.3)))
        assertEquals("", heard(part(" Something made up", 0.8, -1.4)))
        assertFalse("only asked where it works", server.takeRequest().body.readUtf8().contains("verbose_json"))
        assertTrue(Transcriber.doubts("https://api.groq.com/openai/v1", "whisper-large-v3-turbo"))
        assertTrue(Transcriber.doubts("https://api.openai.com/v1", "whisper-1"))
        assertFalse(Transcriber.doubts("https://api.openai.com/v1", "gpt-4o-transcribe"))
        assertFalse(Transcriber.doubts("http://192.168.1.4:8000/v1", "whisper-1"))
    }

    @Test
    fun languageFieldFollowsTheModelFamily() {
        assertEquals("languages[]", Transcriber.languageField("gpt-transcribe"))
        assertEquals("languages[]", Transcriber.languageField("gpt-transcribe-2027-01-01"))
        assertEquals("language", Transcriber.languageField("whisper-1"))
        assertEquals("language", Transcriber.languageField("FunAudioLLM/SenseVoiceSmall"))
    }

    @Test
    fun gptTranscribeSendsLanguagesInsteadOfLanguage() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"text":"hello"}"""))
        t.transcribe(provider(ProviderConfig.Kind.OpenAiCompat, "/v1"), "k", "gpt-transcribe", TranscribeMethod.AudioTranscriptions, wav, "zh")
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("name=\"languages[]\""))
        assertTrue(!body.contains("name=\"language\""))
    }

    @Test
    fun chatInputAudioParsesChoice() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"it rains today"}}]}"""))
        val out = t.transcribe(provider(ProviderConfig.Kind.OpenAiCompat, "/v1"), "k", "m", TranscribeMethod.ChatInputAudio, wav, null)
        val r = server.takeRequest()
        assertEquals("/v1/chat/completions", r.path)
        assertTrue(r.body.readUtf8().contains("input_audio"))
        assertEquals("it rains today", out)
    }

    @Test
    fun geminiInlineParses() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"text":"hello"}]}}]}"""))
        val out = t.transcribe(provider(ProviderConfig.Kind.Gemini, ""), "k", "gemini-x", TranscribeMethod.GeminiInline, wav, null)
        val r = server.takeRequest()
        assertEquals("/v1beta/models/gemini-x:generateContent", r.path)
        assertEquals("k", r.getHeader("x-goog-api-key"))
        assertTrue(r.body.readUtf8().contains("inline_data"))
        assertEquals("hello", out)
    }

    @Test
    fun geminiInlineBaseUrlEndingInV1betaIsNotDoubled() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"text":"hello"}]}}]}"""))
        val out = t.transcribe(provider(ProviderConfig.Kind.Gemini, "/v1beta"), "k", "gemini-x", TranscribeMethod.GeminiInline, wav, null)
        assertEquals("/v1beta/models/gemini-x:generateContent", server.takeRequest().path)
        assertEquals("hello", out)
    }

    @Test
    fun chatInputAudioUriSendsDataUri() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"sunny tomorrow"}}]}"""))
        val out = t.transcribe(provider(ProviderConfig.Kind.OpenAiCompat, "/v1"), "k", "m", TranscribeMethod.ChatInputAudioUri, wav, null)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body, body.contains("\"data\":\"data:audio/wav;base64,"))
        assertTrue(body, body.contains("\"format\":\"wav\""))
        assertEquals("sunny tomorrow", out)
    }

    @Test
    fun chatInputAudioOnlySendsNoInstruction() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"sunny tomorrow"}}]}"""))
        val out = t.transcribe(provider(ProviderConfig.Kind.OpenAiCompat, "/v1"), "k", "m", TranscribeMethod.ChatInputAudioOnly, wav, null)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body, body.contains("data:audio/wav;base64,"))
        assertFalse(body, body.contains("\"type\":\"text\""))
        assertEquals("sunny tomorrow", out)
    }

    @Test
    fun chatInputAudioSendsRawBase64() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"x"}}]}"""))
        t.transcribe(provider(ProviderConfig.Kind.OpenAiCompat, "/v1"), "k", "m", TranscribeMethod.ChatInputAudio, wav, null)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body, "\"input_audio\"" in body)
        assertFalse(body, body.contains("data:audio"))
    }

    @Test
    fun unauthorizedMapsToKey() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad key"}}"""))
        try {
            t.transcribe(provider(ProviderConfig.Kind.OpenAiCompat, "/v1"), "k", "m", TranscribeMethod.AudioTranscriptions, wav, null)
            fail()
        } catch (e: ModelError) {
            assertTrue(e is ModelError.Auth)
        }
    }
}
