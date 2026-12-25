package com.shlok.ezer.core.net

import com.shlok.ezer.core.search.GoogleGroundingSearch
import com.shlok.ezer.core.search.SearxngSearch
import com.shlok.ezer.core.search.WebSearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AwaitBodyTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    /** One byte at a time, so no single read ever takes long. */
    private fun trickle() = MockResponse().setBody("{" + " ".repeat(2_000) + "}").throttleBody(1, 100, TimeUnit.MILLISECONDS)

    @Test fun anErrorWhileReadingReachesTheCaller() = runBlocking {
        server.enqueue(MockResponse().setBody("x"))
        val error = StackOverflowError()
        val thrown = withTimeout(5_000) {
            runCatching { OkHttpClient().newCall(Request.Builder().url(server.url("/")).build()).awaitBody { throw error } }
        }.exceptionOrNull()
        assertTrue("$thrown", thrown is StackOverflowError)
    }

    @Test fun tooDeeplyNestedJsonIsAnInvalidResponse() = runBlocking {
        server.enqueue(MockResponse().setBody("[".repeat(400_000)))
        val result = withTimeout(20_000) { SearxngSearch(server.url("/"), OkHttpClient()).search("q", 1) }
        assertEquals("invalid_response", (result as WebSearchResult.Failure).code)
    }

    @Test fun aServiceThatOnlyTricklesIsStopped() = runBlocking {
        server.enqueue(trickle())
        val started = System.nanoTime()
        val code = JsonHttp.call(
            OkHttpClient(), Request.Builder().url(server.url("/")).build(), "search", timeoutSec = 1, failure = { it.code },
        ) { "ok" }
        assertEquals("offline", code)
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started) < 10)
    }

    @Test fun everySearchHasATotalTimeLimit() = runBlocking {
        val limits = mutableListOf<Long>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            limits += TimeUnit.NANOSECONDS.toSeconds(chain.call().timeout().timeoutNanos())
            chain.proceed(chain.request())
        }.build()
        repeat(2) { server.enqueue(MockResponse().setBody("{}")) }
        SearxngSearch(server.url("/"), client).search("q", 1)
        GoogleGroundingSearch.forGemini(server.url("/").toString(), "k", "gemini", client).search("q", 1)
        assertEquals(listOf(60L, 120L), limits)
    }

    @Test fun cancellingASearchEndsTheCallAtOnce() = runBlocking {
        server.enqueue(trickle())
        val reading = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val client = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun responseBodyStart(call: Call) = reading.countDown()
            override fun callFailed(call: Call, ioe: java.io.IOException) = ended.countDown()
            override fun callEnd(call: Call) = ended.countDown()
        }).build()
        val search = async(Dispatchers.Default) { SearxngSearch(server.url("/"), client).search("q", 1) }
        assertTrue(reading.await(5, TimeUnit.SECONDS))
        withTimeout(2_000) { search.cancelAndJoin() }
        assertTrue(runCatching { search.await() }.exceptionOrNull() is CancellationException)
        assertTrue("the connection is closed too", ended.await(2, TimeUnit.SECONDS))
    }
}
