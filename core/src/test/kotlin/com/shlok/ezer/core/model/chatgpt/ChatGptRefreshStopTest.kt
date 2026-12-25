package com.shlok.ezer.core.model.chatgpt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class ChatGptRefreshStopTest {
    private lateinit var server: MockWebServer
    @Volatile private var stored = ChatGptSession("client", "user", accessToken = "old", refreshToken = "once", scopes = listOf(ChatGptAuth.PLAN_SCOPE))
    @Volatile private var saves = 0

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun tokens() = ChatGptTokens(ChatGptAuth(OkHttpClient(), server.url("/").toString().trimEnd('/')), { stored }, { before, after ->
        if (stored == before) stored = after
        saves++
    })

    /** Stops a task while its renewal is answered slowly. [meanwhile] happens before the answer. */
    private suspend fun stopDuringRenewal(tokens: ChatGptTokens, meanwhile: () -> Unit = {}) = withContext(Dispatchers.Default) {
        server.enqueue(MockResponse().setHeadersDelay(700, TimeUnit.MILLISECONDS).setBody("""{"access_token":"new","refresh_token":"next","expires_in":3600}"""))
        val task = launch { tokens.get(fresh = false) }
        server.takeRequest()
        val before = System.nanoTime()
        task.cancelAndJoin()
        assertTrue("stopping does not wait for the answer", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before) < 500)
        meanwhile()
    }

    @Test fun stoppingATaskDuringARenewalKeepsTheNewToken() = runBlocking {
        val tokens = tokens()
        stopDuringRenewal(tokens)
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"refresh_token_reused"}"""))
        assertEquals("new", tokens.get(fresh = false))
        assertEquals("next", stored.refreshToken)
        assertEquals("the one-time token is sent once", 1, server.requestCount)
    }

    @Test fun signingOutDuringARenewalWins() = runBlocking {
        stopDuringRenewal(tokens()) { stored = stored.signedOut() }
        withTimeout(5_000) { while (saves == 0) delay(20) }
        assertFalse(stored.signedIn)
    }
}
