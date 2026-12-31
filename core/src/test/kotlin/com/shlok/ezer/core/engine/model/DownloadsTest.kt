package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** The last step to a video that is already paid. */
class DownloadsTest {
    @get:Rule val folder = TemporaryFolder()
    private val film = Random(7).nextBytes(300_000)
    private val place get() = folder.root.resolve("v.mp4")

    private fun part(from: Int = 0, status: Int = if (from == 0) 200 else 206) = MockResponse().setResponseCode(status).setHeader("ETag", "\"one\"").setBody(Buffer().write(film, from, film.size - from))
        .apply { if (status == 206) setHeader("Content-Range", "bytes $from-${film.size - 1}/${film.size}") }
    private fun MockResponse.cut() = setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)

    private fun load(vararg answers: MockResponse, max: Long = VideoFile.MAX_BYTES, look: (MockWebServer) -> Unit = {}): Result<Long> = MockWebServer().use { server ->
        answers.forEach(server::enqueue)
        var result: Result<Long>? = null
        runTest { result = runCatching { VideoFile(testHttp).load(server.url("/v.mp4").toString(), place, max) } }
        look(server)
        result!!
    }

    @Test fun `a broken line goes on where it broke`() {
        MockWebServer().use { server ->
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                var asked = 0
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    val from = request.getHeader("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
                    assertEquals(from > 0, request.getHeader("If-Range") == "\"one\"")
                    return part(from).apply { if (asked++ < 2) cut() }
                }
            }
            runTest { assertEquals(film.size.toLong(), VideoFile(testHttp).load(server.url("/").toString(), place)) }
            assertArrayEquals(film, place.readBytes())
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun `a service that cannot go on gives all of it again`() {
        assertEquals(film.size.toLong(), load(part().cut(), part()).getOrThrow())
        assertArrayEquals(film, place.readBytes())
    }

    @Test fun `the wrong rest is not taken`() {
        val wrong = part(100, 206)
        assertEquals(film.size.toLong(), load(part().cut(), wrong, part()).getOrThrow())
        assertArrayEquals(film, place.readBytes())
    }

    @Test fun `an answer that passes is asked again`() {
        for (status in listOf(404, 429, 500, 503)) assertEquals(film.size.toLong(), load(MockResponse().setResponseCode(status), part()).getOrThrow())
        assertTrue(load(MockResponse().setResponseCode(403)).exceptionOrNull().let { it is ModelError.Server && it.status == 403 })
        assertFalse(place.exists())
        load(*Array(7) { MockResponse().setResponseCode(503) }) { assertEquals(6, it.requestCount) }
    }

    @Test fun `there is a largest size, said or not`() {
        assertTrue(load(part(), max = 1_000).exceptionOrNull() is ModelError.BadResponse)
        assertTrue(load(MockResponse().setChunkedBody(Buffer().write(film), 10_000), max = 1_000).exceptionOrNull() is ModelError.BadResponse)
        assertFalse(place.exists())
    }

    @Test fun `stop ends the loading at once and leaves no file`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(part().throttleBody(1_000, 1, TimeUnit.SECONDS))
            val job = async(Dispatchers.IO) { VideoFile(testHttp).load(server.url("/").toString(), place) }
            server.takeRequest()
            val begin = System.nanoTime()
            job.cancelAndJoin()
            assertTrue((System.nanoTime() - begin) / 1_000_000 < 500)
            assertFalse(place.exists())
        }
    }

    @Test fun `the link gets no key and has to be a link`() {
        load(part()) { assertNull(it.takeRequest().getHeader("Authorization")) }
        runTest { assertTrue(runCatching { VideoFile(testHttp).load("file:///etc/passwd", place) }.exceptionOrNull() is ModelError.BadResponse) }
    }
}
