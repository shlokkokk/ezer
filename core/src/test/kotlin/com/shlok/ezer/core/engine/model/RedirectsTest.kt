package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ImageRequest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A client that knows nothing of the rule for keys gets it here. */
class RedirectsTest {
    private val home = MockWebServer()
    private val other = MockWebServer()
    private val http = OkHttpClient()

    @After fun close() { home.shutdown(); other.shutdown() }

    private fun moved(run: (url: String) -> Unit) {
        home.enqueue(MockResponse().setResponseCode(307).setHeader("Location", other.url("/there").toString()))
        other.enqueue(json("{}"))
        val before = other.requestCount
        run(home.url("/v1").toString())
        assertEquals("It was sent on", before + 1, other.requestCount)
        assertTrue(KEY in "${home.takeRequest().headers.toMultimap()}")
        val headers = "${other.takeRequest().headers.toMultimap()}"
        assertFalse(headers, KEY in headers || OWN in headers)
    }

    @Test fun `no key goes on to another host`() {
        val own = mapOf("X-Team" to OWN)
        for (service in Service.entries) moved { url -> runCatching { runBlocking { service.model(url, Options(key = KEY, http = http, headers = own)).complete("", hello, emptyList()) } } }
        moved { url -> runCatching { runBlocking { GeminiImageModel(url, KEY, "m", drawAll, http, own).generate(ImageRequest("x")) } } }
        moved { url -> runBlocking { ModelCatalog(http).anthropic(url, KEY, own) } }
        moved { url -> runBlocking { ModelCatalog(http).gemini(url, KEY, own) } }
    }

    private companion object {
        const val KEY = "secret-key"
        const val OWN = "secret-team"
    }
}
