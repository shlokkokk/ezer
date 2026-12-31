package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.TtsAudioPart
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsError
import com.shlok.ezer.core.model.TtsRequest
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class SpeechTest {
    private val can = TtsCapabilities(maxChars = 100, formats = setOf("wav", "mp3", "pcm"))
    private val wish = TtsRequest("Hello", "alloy")
    private val marks = Marks()
    private val samples = ByteArray(4_000) { (it % 100).toByte() }
    private val wav = Pcm16.wav(samples, 16_000)
    private val pcm = mapOf("Content-Type" to "audio/pcm", "x-audio-sample-rate" to "16000", "x-audio-channels" to "1")

    private fun voice(wire: Wire, base: String = "https://voice.example/v1") = OpenAiSpeechModel(base, "first", "m", can, wire.http, keySupplier = twoKeys(), keyLedger = marks)
    private fun gemini(wire: Wire) = GeminiTtsModel(apiKey = "first", model = "m", capabilities = can, http = wire.http, keySupplier = twoKeys(), keyLedger = marks)
    private fun refusal(field: String) = says("""{"error":{"message":"Unknown parameter: '$field'","param":"$field"}}""", 400)

    /** The parts, and the error at the end if there was one. */
    private fun hear(model: OpenAiSpeechModel, request: TtsRequest = wish): Pair<List<TtsAudioPart>, Throwable?> = runBlocking {
        val parts = ArrayList<TtsAudioPart>()
        parts to runCatching { model.streamAudio(request).collect { parts += it } }.exceptionOrNull()
    }
    private fun bytes(parts: List<TtsAudioPart>) = parts.map { (it as TtsAudioPart.Pcm).bytes }.fold(ByteArray(0), ByteArray::plus)

    @Test fun `a whole answer`() = runBlocking {
        val wire = Wire { _, _ -> Said(200, wav, "application/octet-stream") }
        val made = voice(wire).synthesize(wish.copy(speed = 1.5f))
        assertArrayEquals(wav, made.bytes)
        assertEquals(listOf("audio/wav", 16_000, 125L), listOf(made.mime, made.sampleRate, made.durationMs))
        assertEquals("""{"model":"m","input":"Hello","voice":"alloy","response_format":"wav","speed":1.5}""", wire.asked.single().body)
        assertEquals(listOf("+first"), marks.all)
    }

    @Test fun `7_56 a WAV without its length gets it`() = runBlocking {
        for (unknown in listOf(-1, 0x7FFFFFFF)) {
            val open = wav.copyOf().also { java.nio.ByteBuffer.wrap(it).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(4, unknown).putInt(40, unknown) }
            assertArrayEquals(wav, voice(Wire { _, _ -> Said(200, open, "audio/wav") }).synthesize(wish).bytes)
        }
    }

    @Test fun `9_3_5 nothing is spoken twice`() = runBlocking {
        val unclear = mapOf<String, () -> Said>("line" to { broken() }, "500" to { says("{}", 500) }, "408" to { says("", 408) }, "junk" to { says("<html>") }, "json" to { says("""{"error":"x"}""") }, "empty" to { Said(200, ByteArray(0), "audio/pcm") })
        for ((about, answer) in unclear) {
            val one = Wire { _, _ -> answer() }
            assertTrue(about, runCatching { voice(one).synthesize(wish) }.isFailure)
            assertEquals(about, 1, one.asked.size)
            val stream = Wire { _, _ -> answer() }
            assertTrue(about, hear(voice(stream)).second != null)
            assertEquals(about, 1, stream.asked.size)
            val google = Wire { _, _ -> answer() }
            assertTrue(about, runCatching { gemini(google).synthesize(wish) }.isFailure)
            assertEquals(about, 1, google.asked.size)
        }
        assertFalse(marks.all.toString(), marks.all.any { it.startsWith("-") })
    }

    @Test fun `nothing is spoken twice on a real line`() {
        for (answer in listOf(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST), MockResponse().setResponseCode(408), MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))) MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(wav)))
            server.enqueue(answer)
            repeat(3) { server.enqueue(MockResponse().setBody(Buffer().write(wav))) }
            val model = OpenAiSpeechModel(server.url("/v1").toString(), "k", "m", can, testHttp)
            runBlocking { model.synthesize(wish) }
            assertTrue(failure { runBlocking { model.synthesize(wish) } } is ModelError)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun `7_57 raw sound comes in whole frames and complete`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "audio/pcm").setHeader("x-audio-sample-rate", "16000").setHeader("x-audio-channels", "2").setChunkedBody(Buffer().write(samples), 333))
            val (parts, error) = hear(OpenAiSpeechModel(server.url("/v1").toString(), "k", "m", can, testHttp))
            assertEquals(null, error)
            assertTrue(parts.all { it is TtsAudioPart.Pcm && it.bytes.size % 4 == 0 && it.sampleRate == 16_000 && it.channels == 2 })
            assertArrayEquals(samples, bytes(parts))
        }
    }

    @Test fun `7_57 half a sample at the end is an error after the good part`() {
        val wire = Wire { _, _ -> Said(200, samples + 1, "audio/pcm", pcm) }
        val (parts, error) = hear(voice(wire))
        assertTrue("$error", error is TtsError.BadAudio)
        assertArrayEquals(samples, bytes(parts))
        assertEquals(1, wire.asked.size)
    }

    @Test fun `7_57 the sound before a broken line is heard`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("x-audio-sample-rate", "16000").setHeader("x-audio-channels", "1").setHeader("Content-Type", "audio/pcm").setBody(Buffer().write(ByteArray(40_000))).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
            val (parts, error) = hear(OpenAiSpeechModel(server.url("/v1").toString(), "k", "m", can, testHttp))
            assertTrue("$error", error is ModelError.Network)
            assertTrue(bytes(parts).size >= 16_000)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun `7_58 a service that does not know streams is asked for a file`() {
        for (no in listOf(refusal("stream_format"), refusal("response_format"), says("", 501))) {
            val wire = Wire { _, n -> if (n == 0) no else Said(200, wav, "audio/wav") }
            val (parts, error) = hear(voice(wire))
            assertEquals(null, error)
            assertArrayEquals(wav, (parts.single() as TtsAudioPart.Complete).response.bytes)
            assertEquals(2, wire.asked.size)
            assertFalse("stream_format" in wire.asked[1].body)
        }
        val busy = Wire { _, n -> if (n < 2) says("", if (n == 0) 401 else 429) else Said(200, wav) }
        assertTrue(hear(voice(busy)).second is ModelError.RateLimited)
        assertEquals("only another key, never another way", 2, busy.asked.size)
        val other = Wire { _, _ -> says("""{"error":{"message":"bad input"}}""", 400) }
        assertTrue(hear(voice(other)).second is ModelError.Server)
        assertEquals(1, other.asked.size)
    }

    @Test fun `what the service does not say about raw sound is as OpenAI defines it`() {
        fun heard(type: String, headers: Map<String, String> = emptyMap()) = hear(voice(Wire { _, _ -> Said(200, samples, type, headers) }))
        assertEquals(24_000, (heard("application/octet-stream").first.first() as TtsAudioPart.Pcm).sampleRate)
        assertEquals(16_000, (heard("audio/pcm;rate=16000").first.first() as TtsAudioPart.Pcm).sampleRate)
        assertTrue(heard("audio/pcm", mapOf("x-audio-sample-rate" to "fast")).second is TtsError.BadAudio)
    }

    @Test fun `a file of raw sound that is refused gives the reason of the service`() = runBlocking {
        val error = runCatching { voice(Wire { _, _ -> refusal("response_format") }).synthesize(wish.copy(format = "pcm")) }.exceptionOrNull()
        assertTrue("$error", error is com.shlok.ezer.core.model.ModelError)
    }

    @Test fun `raw sound instead of a file becomes a file`() = runBlocking {
        assertArrayEquals(wav, voice(Wire { _, _ -> Said(200, samples + 1, "audio/pcm", pcm) }).synthesize(wish).bytes)
    }

    @Test fun `a file instead of a stream is taken`() {
        val wire = Wire { _, _ -> Said(200, wav, "audio/wav") }
        val (parts, error) = hear(voice(wire))
        assertEquals(null, error)
        assertArrayEquals(wav, (parts.single() as TtsAudioPart.Complete).response.bytes)
    }

    @Test fun `there is a largest size`() = runBlocking {
        val huge = Wire { _, _ -> Said(200, ByteArray(21 * 1024 * 1024), "audio/pcm", pcm) }
        assertTrue(hear(voice(huge)).second is TtsError.TooLarge)
        assertTrue(runCatching { voice(huge).synthesize(wish) }.exceptionOrNull() is TtsError.TooLarge)
    }

    @Test fun `what the voice cannot do is never sent`() = runBlocking {
        val wire = Wire { _, _ -> Said(200, wav) }
        for (wrong in listOf(wish.copy(text = " "), wish.copy(text = "x".repeat(101)), wish.copy(format = "ogg"), wish.copy(voice = null)))
            assertTrue("$wrong", runCatching { voice(wire).synthesize(wrong) }.exceptionOrNull() is TtsError.Unsupported)
        assertTrue(runCatching { voice(wire, "no address").synthesize(wish) }.exceptionOrNull() is TtsError.Unsupported)
        assertEquals(0, wire.asked.size)
        voice(wire, "https://api.openai.com/v1").synthesize(wish.copy(voice = null))
        assertTrue("\"voice\":\"alloy\"" in wire.asked.single().body)
    }

    @Test fun `Google sends raw sound that becomes a file`() = runBlocking {
        fun answer(mime: String, sound: ByteArray) = says("""{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"$mime","data":"${Base64.getEncoder().encodeToString(sound)}"}}]}}]}""")
        val made = gemini(Wire { _, _ -> answer("audio/L16;codec=pcm;rate=16000", samples + 1) }).synthesize(wish)
        assertArrayEquals(wav, made.bytes)
        assertEquals(24_000, gemini(Wire { _, _ -> answer("audio/L16", samples) }).synthesize(wish).sampleRate)
        assertArrayEquals(wav, gemini(Wire { _, _ -> answer("audio/wav", wav) }).synthesize(wish).bytes)
        assertTrue(runCatching { gemini(Wire { _, _ -> answer("audio/L16", ByteArray(0)) }).synthesize(wish) }.exceptionOrNull() is TtsError.BadAudio)
        val wire = Wire { _, _ -> answer("audio/L16", samples) }
        gemini(wire).synthesize(wish)
        assertEquals("first", wire.asked[0].headers["x-goog-api-key"])
        assertFalse("first" in wire.asked[0].url.toString())
    }

    @Test fun `types are read from the first bytes`() {
        fun of(vararg bytes: Int) = SoundHead.mimeOf(ByteArray(16).also { all -> bytes.forEachIndexed { at, b -> all[at] = b.toByte() } })
        assertEquals("audio/mpeg", of(0xFF, 0xFB))
        assertEquals("audio/aac", of(0xFF, 0xF1))
        assertEquals("audio/mpeg", of('I'.code, 'D'.code, '3'.code))
        assertEquals("audio/ogg", of('O'.code, 'g'.code, 'g'.code, 'S'.code))
        assertEquals("audio/flac", of('f'.code, 'L'.code, 'a'.code, 'C'.code))
        assertEquals(null, of(1, 2))
        assertEquals(null, SoundHead.mimeOf(ByteArray(0)))
    }

    @Test fun `9_2_21 an odd number of bytes does not break the change of speed`() {
        val change = Pcm16.Upsampler16To24()
        val whole = Pcm16.Upsampler16To24().convert(samples, samples.size)
        val pieces = listOf(0 until 5, 5 until 6, 6 until 1_001, 1_001 until samples.size).map { samples.sliceArray(it) }.map { change.convert(it, it.size) }.fold(ByteArray(0), ByteArray::plus)
        assertArrayEquals(whole, pieces)
    }
}
