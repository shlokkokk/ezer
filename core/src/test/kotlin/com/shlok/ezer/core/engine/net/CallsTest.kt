package com.shlok.ezer.core.engine.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class CallsTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun call(client: OkHttpClient = http) = client.newCall(Request.Builder().url(server.url("/")).build())
    private fun trickle() = MockResponse().setBody("x".repeat(2_000)).throttleBody(1, 100, TimeUnit.MILLISECONDS)

    @Test fun everyThrowableOfTheReaderReachesTheCallerAndTheConnectionIsFree() = runBlocking {
        for (problem in listOf(IOException("io"), IllegalStateException("state"), StackOverflowError(), AssertionError("error"))) {
            server.enqueue(MockResponse().setBody("x"))
            val thrown = withTimeout(5_000) { runCatching { call().awaitBody { throw problem } } }.exceptionOrNull()
            assertEquals(problem.javaClass, thrown?.javaClass)
        }
        assertEquals(http.connectionPool.connectionCount(), http.connectionPool.idleConnectionCount())
    }

    @Test fun theLimitCoversASlowBody() = runBlocking {
        server.enqueue(trickle())
        val started = System.nanoTime()
        val thrown = runCatching { call().awaitBody(1) { it.body!!.string() } }.exceptionOrNull()
        assertTrue("$thrown", thrown is IOException)
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started) < 5)
    }

    @Test fun theLimitCoversANameLookupThatHangs() = runBlocking {
        val end = CountDownLatch(1)
        val slow = http.newBuilder().dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> { end.await(20, TimeUnit.SECONDS); throw IOException("late") }
        }).build()
        val request = Request.Builder().url("http://slow.example.test/").build()
        val thrown = withTimeout(5_000) { runCatching { slow.newCall(request).awaitBody(1) { } } }.exceptionOrNull()
        end.countDown()
        assertTrue("$thrown", thrown is IOException)
    }

    @Test fun aTestClockThatJumpsDoesNotEndTheCall() = runTest {
        server.enqueue(MockResponse().setBody("ok").setBodyDelay(200, TimeUnit.MILLISECONDS))
        assertEquals("ok", call().awaitBody(30) { it.body!!.string() })
    }

    @Test fun cancellingReturnsAtOnceInEveryPhase() = runBlocking {
        for (answer in listOf(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE), trickle())) {
            server.enqueue(answer)
            val call = call()
            val job = async(Dispatchers.Default) { call.awaitBody { it.body!!.string() } }
            server.takeRequest(5, TimeUnit.SECONDS)
            withTimeout(2_000) { job.cancelAndJoin() }
            assertTrue(call.isCanceled())
        }
    }

    @Test fun cancellingReturnsWhileTheReaderStillWorks() = runBlocking {
        server.enqueue(MockResponse().setBody("x"))
        val reading = CompletableDeferred<Unit>()
        val end = CountDownLatch(1)
        val job = async(Dispatchers.Default) { call().awaitBody { reading.complete(Unit); end.await(20, TimeUnit.SECONDS) } }
        reading.await()
        withTimeout(2_000) { job.cancelAndJoin() }
        end.countDown()
    }

    @Test fun jsonFieldsAreReadStrictlyOrAsText() {
        val o = Json.parseToJsonElement("""{"s":" a ","n":1.5,"b":true,"z":null,"o":{},"l":[]}""").jsonObject
        assertEquals(" a ", o.str("s"))
        listOf("n", "b", "z", "o", "l", "missing").forEach { assertNull(it, o.str(it)) }
        assertEquals(listOf(" a ", "1.5", "true"), listOf("s", "n", "b").map { o.scalar(it) })
        listOf("z", "o", "l", "missing").forEach { assertNull(it, o.scalar(it)) }
    }

    @Test fun brokenAndEndlesslyNestedJsonIsNoObject() {
        listOf("", "[]", "null", "{", "<html>", "[".repeat(400_000), "{\"a\":".repeat(400_000)).forEach { assertNull(Json.jsonObjectOrNull(it)) }
        assertFalse(Json.jsonObjectOrNull("""{"a":1}""")!!.isEmpty())
    }
}
