package com.shlok.ezer.core.engine.channels

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SlackEngineTest {

    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .build()

    @Test
    fun tokenValidationAndTimestampComparison() {
        assertTrue(SlackApi.isValidBotTokenFormat("Bearer xoxb-${"1".repeat(20)}"))
        assertTrue(SlackApi.isValidAppTokenFormat("xapp-${"2".repeat(20)}"))
        assertFalse(SlackApi.isValidBotTokenFormat("xapp-${"2".repeat(20)}"))
        assertFalse(slackTsAfter("1700000000.000100", "1700000000.0001"))
        assertTrue(slackTsAfter("1700000000.0002", "1700000000.000100"))
    }

    @Test
    fun postMessageNeverGoesOutTwiceWhenConnectionDrops() = runBlocking {
        val hits = AtomicInteger(0)
        FakeChannelServer { _, _, _ ->
            val n = hits.incrementAndGet()
            if (n == 1) FakeChannelServer.FakeAction.Respond(200, """{"ok":true,"ts":"1.0"}""")
            else FakeChannelServer.FakeAction.DropAfterRequest()
        }.use { server ->
            val api = SlackApi(client, server.baseUrl)
            api.postMessage("xoxb-test-token-1234567890", "D1", "warmup")
            val before = hits.get()
            val err = runCatching {
                api.postMessage("xoxb-test-token-1234567890", "D1", "send once")
            }.exceptionOrNull()
            assertTrue(err is IOException)
            assertEquals(before + 1, hits.get())
        }
    }

    @Test
    fun allAuthErrorsThrowSlackAuthException() = runBlocking {
        for (word in SlackApi.AUTH_ERRORS) {
            FakeChannelServer { _, _, _ ->
                FakeChannelServer.FakeAction.Respond(200, """{"ok":false,"error":"$word"}""")
            }.use { server ->
                val api = SlackApi(client, server.baseUrl)
                val err = runCatching { api.authTest("xoxb-${"a".repeat(20)}") }.exceptionOrNull()
                assertTrue("Expected SlackAuthException for $word", err is SlackAuthException)
                assertEquals(word, (err as SlackAuthException).errorCode)
            }
        }
    }

    @Test
    fun rateLimit429RetriesOnceThenThrowsIoException() = runBlocking {
        val hits = AtomicInteger(0)
        FakeChannelServer { _, _, _ ->
            hits.incrementAndGet()
            FakeChannelServer.FakeAction.Respond(429, """{}""", headers = mapOf("Retry-After" to "0"))
        }.use { server ->
            val api = SlackApi(client, server.baseUrl)
            val err = runCatching { api.postMessage("xoxb-${"a".repeat(20)}", "D1", "hi") }.exceptionOrNull()
            assertNotNull(err)
            assertTrue(err is IOException)
            assertEquals(2, hits.get())
        }
    }

    @Test
    fun disallowedHostsNeverReceiveRequestAndHtmlIsRejected() = runBlocking {
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.Respond(200, "<html>login</html>", contentType = "text/html")
        }.use { server ->
            val api = SlackApi(client, server.baseUrl)
            val bad1 = runCatching { api.downloadPrivateFile("xoxb-${"a".repeat(20)}", "https://slack.com.evil.org/f") }.exceptionOrNull()
            val bad2 = runCatching { api.downloadPrivateFile("xoxb-${"a".repeat(20)}", "http://files.slack.com/f") }.exceptionOrNull()
            assertTrue(bad1 is IOException)
            assertTrue(bad2 is IOException)
            assertEquals(0, server.requests.size)

            val html = runCatching { api.downloadPrivateFile("xoxb-${"a".repeat(20)}", "${server.baseUrl}/f.png") }.exceptionOrNull()
            assertTrue(html is IOException)
            assertTrue(html!!.message.orEmpty().contains("HTML"))
        }
    }

    @Test
    fun appManifestContainsOnlyRequiredScopesAndEvents() {
        val manifest = SlackApi.appManifestJson()
        for (scope in listOf("app_mentions:read", "chat:write", "im:history", "files:read", "files:write")) {
            assertTrue("Missing scope $scope", manifest.contains(scope))
        }
        assertTrue(manifest.contains("app_mention"))
        assertTrue(manifest.contains("message.im"))
        assertTrue(manifest.contains("socket_mode_enabled"))
    }
}
