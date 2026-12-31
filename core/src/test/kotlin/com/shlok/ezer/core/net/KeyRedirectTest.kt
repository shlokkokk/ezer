package com.shlok.ezer.core.net

import com.shlok.ezer.core.engine.model.ModelCatalog
import com.shlok.ezer.core.search.GoogleGroundingSearch
import com.shlok.ezer.core.search.YouSearch
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class KeyRedirectTest {
    private lateinit var service: MockWebServer
    private lateinit var other: MockWebServer
    private val client = NetProxy { "" }.client()

    @Before fun setUp() {
        service = MockWebServer().also { it.start() }
        other = MockWebServer().also { it.start() }
    }

    @After fun tearDown() {
        service.shutdown()
        other.shutdown()
    }

    /** The other server under another host name than [service], which is `localhost`. */
    private fun elsewhere(path: String) = "http://127.0.0.1:${other.port}$path"

    private fun redirectAway(code: Int = 307) {
        service.enqueue(MockResponse().setResponseCode(code).setHeader("Location", elsewhere("/taken")))
        other.enqueue(MockResponse().setBody("{}"))
    }

    private fun MockWebServer.next(): RecordedRequest = takeRequest(5, TimeUnit.SECONDS)!!

    @Test fun searchKeysStayWithTheSearchService() = runBlocking<Unit> {
        redirectAway()
        YouSearch("you-key", client, keyedUrl = "http://localhost:${service.port}/v1/search".toHttpUrl()).search("q", 1)
        assertEquals("you-key", service.next().getHeader("X-API-Key"))
        assertFalse(other.next().headers.toString().contains("you-key"))

        redirectAway()
        GoogleGroundingSearch.forGemini("http://localhost:${service.port}", "google-key", "gemini", client).search("q", 1)
        assertEquals("google-key", service.next().getHeader("x-goog-api-key"))
        assertFalse(other.next().headers.toString().contains("google-key"))
    }

    @Test fun modelKeysAndOwnHeadersStayWithTheProvider() = runBlocking<Unit> {
        redirectAway(302)
        ModelCatalog(client).anthropic("http://localhost:${service.port}", "claude-key", mapOf("X-Gateway-Secret" to "own-secret"))
        val asked = service.next()
        assertEquals("claude-key", asked.getHeader("x-api-key"))
        assertEquals("own-secret", asked.getHeader("X-Gateway-Secret"))
        val taken = other.next().headers.toString()
        assertFalse(taken, taken.contains("claude-key"))
        assertFalse(taken, taken.contains("own-secret"))
    }

    @Test fun plainHeadersStillArriveAfterARedirect() {
        redirectAway(302)
        val request = Request.Builder().url("http://localhost:${service.port}/file")
            .header("User-Agent", "Ezer").header("Accept", "application/zip").header("Range", "bytes=5-").header("xi-api-key", "voice-key").build()
        client.newCall(request).execute().close()
        val taken = other.next()
        assertEquals("Ezer", taken.getHeader("User-Agent"))
        assertEquals("application/zip", taken.getHeader("Accept"))
        assertEquals("bytes=5-", taken.getHeader("Range"))
        assertNull(taken.getHeader("xi-api-key"))
    }

    @Test fun aRedirectOnTheSameHostKeepsTheKey() {
        service.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/v2"))
        service.enqueue(MockResponse())
        client.newCall(Request.Builder().url(service.url("/v1")).header("x-api-key", "k").build()).execute().close()
        service.next()
        assertEquals("k", service.next().getHeader("x-api-key"))
    }

    @Test fun onlyTheSameServiceOrItsHttpsAddressMayHaveTheKey() {
        fun same(a: String, b: String) = KeyRedirects.sameService(a.toHttpUrl(), b.toHttpUrl())
        assertTrue(same("https://api.example.com/a", "https://api.example.com/b?c=d"))
        assertTrue(same("http://api.example.com/", "https://api.example.com/"))
        assertFalse("not in the clear", same("https://api.example.com/", "http://api.example.com/"))
        assertFalse(same("https://api.example.com/", "https://api.example.com:8443/"))
        assertFalse(same("https://api.example.com/", "https://example.com/"))
    }
}
