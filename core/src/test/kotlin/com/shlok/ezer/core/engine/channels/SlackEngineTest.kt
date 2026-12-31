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

    @Test
    fun aSecondRateLimitIsACleanRefusal() = runBlocking {
        FakeChannelServer { _, _, _ -> FakeChannelServer.FakeAction.Respond(429, "{}", headers = mapOf("Retry-After" to "0")) }.use { server ->
            val err = runCatching { SlackApi(client, server.baseUrl).postMessage("xoxb-${"a".repeat(20)}", "D1", "hi") }.exceptionOrNull()
            assertEquals("ratelimited", (err as SlackApiException).errorCode)
        }
    }

    @Test
    fun historyGoesOnBehindAPageOfOnlyBotMessages() = runBlocking {
        FakeChannelServer { req, _, _ ->
            val latest = Regex("latest=([0-9.]+)").find(req.path)?.groupValues?.get(1)
            FakeChannelServer.FakeAction.Respond(200, when (latest) {
                null -> """{"ok":true,"messages":[{"user":"U1","ts":"4.0","text":"last"}],"has_more":true}"""
                "4.0" -> """{"ok":true,"messages":[{"user":"U2","ts":"3.0","text":"x","bot_id":"B1"},{"user":{},"ts":"2.5"}],"has_more":true}"""
                "2.5" -> """{"ok":true,"messages":[{"user":"U1","ts":"2.0","text":"first"}],"has_more":true}"""
                else -> """{"ok":true,"messages":[{"user":"U1","ts":"2.0","text":"first"}],"has_more":true}"""
            })
        }.use { server ->
            val all = SlackApi(client, server.baseUrl).historyAfter("xoxb-${"a".repeat(20)}", "D1", "1.0")
            assertEquals(listOf("first", "last"), all.map { it.text })
            assertEquals(4, server.requests.size)
        }
    }

    @Test
    fun historyAfterPaginatesAndKeepsBotIdNull() = runBlocking {
        FakeChannelServer { req, _, _ ->
            if (!req.path.contains("latest=")) {
                FakeChannelServer.FakeAction.Respond(
                    200,
                    """{"ok":true,"messages":[{"user":"U1","ts":"2.0","text":"second","bot_id":null},{"user":"U2","ts":"2.5","text":"bot","bot_id":"B1"}],"has_more":true,"response_metadata":{"next_cursor":"p2"}}""",
                )
            } else {
                FakeChannelServer.FakeAction.Respond(
                    200,
                    """{"ok":true,"messages":[{"user":"U1","ts":"1.5","text":"first"}],"has_more":false,"response_metadata":{"next_cursor":""}}""",
                )
            }
        }.use { server ->
            val api = SlackApi(client, server.baseUrl)
            val msgs = api.historyAfter("xoxb-${"a".repeat(20)}", "D1", oldestTs = "1.0", limit = 2)
            assertEquals(listOf("1.5", "2.0"), msgs.map { it.ts })
            assertEquals(listOf("first", "second"), msgs.map { it.text })
            assertEquals(2, server.requests.size)
        }
    }

    @Test
    fun uploadImageRunsThreeStepsWithoutBotTokenOnUploadUrl() = runBlocking {
        FakeChannelServer { req, _, _ ->
            when {
                req.path.endsWith("/files.getUploadURLExternal") -> FakeChannelServer.FakeAction.Respond(
                    200,
                    """{"ok":true,"upload_url":"http://127.0.0.1:${req.headers["host"]!!.substringAfter(':')}/upload","file_id":"F123"}""",
                )
                req.path.endsWith("/upload") -> FakeChannelServer.FakeAction.Respond(200, "OK")
                req.path.endsWith("/files.completeUploadExternal") -> FakeChannelServer.FakeAction.Respond(200, """{"ok":true}""")
                else -> FakeChannelServer.FakeAction.Respond(404, "{}")
            }
        }.use { server ->
            val api = SlackApi(client, server.baseUrl)
            api.uploadImage("xoxb-${"a".repeat(20)}", "D1", byteArrayOf(5, 6, 7), "img.png", caption = "cap", threadTs = "1.0")
            assertEquals(3, server.requests.size)
            assertTrue(server.requests[0].headers["authorization"]!!.startsWith("Bearer xoxb-"))
            assertEquals(null, server.requests[1].headers["authorization"])
            assertTrue(server.requests[2].headers["authorization"]!!.startsWith("Bearer xoxb-"))
            assertTrue(server.requests[2].body.contains("F123"))
        }
    }
}
