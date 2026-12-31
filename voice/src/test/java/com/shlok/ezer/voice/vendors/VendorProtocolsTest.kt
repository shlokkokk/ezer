package com.shlok.ezer.voice.vendors

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.engine.model.Pcm16
import com.shlok.ezer.voice.model.VoiceErrorCategory
import com.shlok.ezer.voice.model.VoiceFailover
import com.shlok.ezer.voice.model.VoiceModelError
import com.shlok.ezer.voice.vendors.VendorHttp.path
import com.shlok.ezer.voice.vendors.VendorHttp.string
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.SocketTimeoutException
import java.util.Base64

class VendorProtocolsTest {
    private fun obj(text: String) = VendorHttp.json.parseToJsonElement(text).jsonObject

    @Test fun `wav round trip keeps samples and rate`() {
        val samples = ShortArray(100) { (it * 300 - 15000).toShort() }
        val decoded = Pcm16.parseWav(Pcm16.wav(Pcm16.toBytes(samples), 24_000))!!
        assertEquals(24_000, decoded.sampleRate)
        assertArrayEquals(samples, decoded.samples)
    }

    @Test fun `resample halves length from 16k to 8k`() {
        assertEquals(800, Pcm16.resample(ShortArray(1600), 16_000, 8_000).size)
    }

    @Test fun `concatenated json objects split even with braces in strings`() {
        val list = VendorHttp.jsonObjects("""{"a":"}{"}
{"b":{"c":1}}{"d":2}""")
        assertEquals(3, list.size)
        assertEquals("}{", list[0].path("a").string())
    }

    @Test fun `minimax maps status codes and decodes hex pcm`() {
        val ok = VendorTts.parseMiniMax(obj("""{"data":{"audio":"0102"},"extra_info":{"audio_sample_rate":24000},"base_resp":{"status_code":0}}"""))
        assertArrayEquals(byteArrayOf(1, 2), ok.pcm)
        assertThrows(ModelError.Auth::class.java) {
            VendorTts.parseMiniMax(obj("""{"base_resp":{"status_code":1004,"status_msg":"auth"}}"""))
        }
    }

    @Test fun `azure and deepgram parsing`() {
        assertEquals("hello", VendorStt.parseAzure(obj("""{"RecognitionStatus":"Success","DisplayText":"hello"}""")))
        assertEquals("", VendorStt.parseAzure(obj("""{"RecognitionStatus":"NoMatch"}""")))
        assertEquals("hi", VendorStt.parseDeepgram(obj("""{"results":{"channels":[{"alternatives":[{"transcript":"hi"}]}]}}""")))
        assertEquals("en-US", VendorStt.azureLocale(null))
        assertEquals("en-US", VendorStt.azureLocale("en"))
    }

    @Test fun `azure ssml escapes text and takes locale from voice`() {
        val ssml = VendorTts.azureSsml("a<b", "en-US-JennyNeural", 1f)
        assertTrue(ssml.contains("xml:lang='en-US'"))
        assertTrue(ssml.contains("a&lt;b"))
    }

    @Test fun `long text is cut at sentence marks within the limit`() {
        val text = "\u7b2c\u4e00\u53e5\u8bdd\u8bf4\u5b8c\u4e86\u3002\u7b2c\u4e8c\u53e5\u8bdd\u4e5f\u8bf4\u5b8c\u4e86\u3002\u7b2c\u4e09\u53e5\u3002"
        val pieces = VendorTts.pieces(text, 10)
        assertTrue(pieces.all { it.length <= 10 })
        assertEquals(text, pieces.joinToString(""))
    }

    @Test fun `vendor model joins pieces into one wav at the first rate`() = runBlocking {
        val calls = mutableListOf<String>()
        val model = VendorTtsModel("m", TtsCapabilities(), "v", 4) { text, voice, _ ->
            calls += "$voice:$text"
            PcmAudio(ByteArray(text.length * 2), 16_000)
        }
        val out = model.synthesize(TtsRequest("ab. cd."))
        assertEquals(listOf("v:ab.", "v:cd."), calls)
        val decoded = Pcm16.parseWav(out.bytes)!!
        assertEquals(16_000, decoded.sampleRate)
        assertEquals(6, decoded.samples.size)
    }

    @Test fun `a wait that runs out of time is a timeout error, cancelling the caller stays a cancellation`() = runBlocking {
        val thrown = assertThrows(ModelError.Network::class.java) {
            runBlocking { VendorHttp.within(50, "wait") { delay(60_000); "late" } }
        }
        assertTrue(thrown.cause is SocketTimeoutException)
        assertEquals("ok", VendorHttp.within(60_000, "wait") { "ok" })

        var seen: Throwable? = null
        val started = CompletableDeferred<Unit>()
        val job = launch {
            try {
                VendorHttp.within(60_000, "wait") { started.complete(Unit); delay(60_000); "late" }
            } catch (e: Throwable) {
                seen = e
                throw e
            }
        }
        started.await()
        job.cancelAndJoin()
        assertTrue(seen is CancellationException)
        assertFalse(seen is TimeoutCancellationException)
    }

    /** A local server that accepts the request and never answers, so the handshake can only time out. */
    private fun withSilentServer(block: (url: String) -> Unit) {
        val server = MockWebServer()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.start()
        try {
            block(server.url("/").toString())
        } finally {
            server.shutdown()
        }
    }

    @Test fun `socket open that times out is a timeout error, not a cancellation`() {
        withSilentServer { url ->
            val thrown = assertThrows(ModelError.Network::class.java) {
                runBlocking { VendorHttp.openSocket(url, OkHttpClient(), timeoutMs = 200) }
            }
            assertTrue(thrown.cause is SocketTimeoutException)
            assertEquals(VoiceErrorCategory.TIMEOUT, VoiceModelError.from(thrown).category)
            assertTrue(VoiceFailover.canTryNext(thrown))
        }
    }

    @Test fun `socket open that times out moves the chain to the next model`() {
        withSilentServer { url ->
            val tried = mutableListOf<String>()
            val result = runBlocking {
                VoiceFailover.run(listOf("a", "b"), { it }) { m, _ ->
                    tried += m
                    if (m == "a") VendorHttp.openSocket(url, OkHttpClient(), timeoutMs = 200)
                    "ok:$m"
                }
            }
            assertEquals("ok:b", result)
            assertEquals(listOf("a", "b"), tried)
        }
    }
}
