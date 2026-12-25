package com.shlok.ezer.core.engine.channels

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class TelegramEngineTest {

    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .writeTimeout(2, TimeUnit.SECONDS)
        .build()

    @Test
    fun tokenSanitizePreservesBotHelloAndValidatesFormat() {
        assertEquals("botHello", TelegramApi.sanitizeToken("botHello"))
        val valid = "123456:${"a".repeat(24)}"
        assertEquals(valid, TelegramApi.sanitizeToken("  \"bot$valid\"  "))
        assertTrue(TelegramApi.isValidTokenFormat("bot$valid"))
        assertFalse(TelegramApi.isValidTokenFormat("12:short"))
    }

    @Test
    fun droppedResponseBodyFailsPromptlyInsteadOfHanging() = runBlocking {
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.DropMidBody(declaredLength = 10_000, partialBody = "{\"ok\":true,\"res")
        }.use { server ->
            val api = TelegramApi(client, server.baseUrl)
            val startMs = System.currentTimeMillis()
            val err = runCatching { api.getUpdatesCancellable("123456:${"a".repeat(24)}", 0, 1) }.exceptionOrNull()
            val elapsedMs = System.currentTimeMillis() - startMs
            assertTrue("Expected IOException on mid-body drop, got $err", err is IOException)
            assertTrue("Must not hang (took ${elapsedMs}ms)", elapsedMs < 4_000L)
        }
    }

    @Test
    fun sendMessageNeverGoesOutTwiceWhenConnectionDrops() = runBlocking {
        val hits = AtomicInteger(0)
        FakeChannelServer { _, _, _ ->
            val n = hits.incrementAndGet()
            if (n == 1) FakeChannelServer.FakeAction.Respond(200, """{"ok":true,"result":{"message_id":1}}""")
            else FakeChannelServer.FakeAction.DropAfterRequest()
        }.use { server ->
            val api = TelegramApi(client, server.baseUrl)
            val token = "123456:${"a".repeat(24)}"
            api.sendMessage(token, 1L, "warmup")
            val before = hits.get()
            val err = runCatching { api.sendMessage(token, 1L, "once only") }.exceptionOrNull()
            assertTrue(err is IOException)
            assertEquals(before + 1, hits.get())
        }
    }

    @Test
    fun brokenJsonOn200ThrowsUncertainTelegramHttpException() = runBlocking {
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.Respond(200, "not-json{{{")
        }.use { server ->
            val api = TelegramApi(client, server.baseUrl)
            val err = runCatching { api.sendMessage("123456:${"a".repeat(24)}", 1L, "hello") }.exceptionOrNull()
            assertTrue("Must throw TelegramHttpException (Uncertain), got $err", err is TelegramHttpException)
            assertFalse(err is TelegramApiException)
        }
    }

    @Test
    fun revokedToken404AndTokenScrubbedFromErrors() = runBlocking {
        val token = "123456:${"z".repeat(24)}"
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.Respond(404, """{"ok":false,"error_code":404,"description":"Not Found $token"}""")
        }.use { server ->
            val api = TelegramApi(client, server.baseUrl)
            val err = runCatching { api.getMe(token) }.exceptionOrNull()
            assertTrue(err is TelegramApiException)
            assertTrue(err!!.isRevokedToken())
            assertFalse("Token must never appear in error message", err.message.orEmpty().contains(token))
        }
    }

    @Test
    fun malformedSingleUpdateIsPassedOverAndItsNumberKept() = runBlocking {
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.Respond(
                200,
                """{"ok":true,"result":[{"update_id":1,"message":{"message_id":10,"chat":{"id":5},"text":"ok"}},{"update_id":2,"message":{"broken":true}}]}""",
            )
        }.use { server ->
            val api = TelegramApi(client, server.baseUrl)
            val updates = api.getUpdatesCancellable("123456:${"a".repeat(24)}", 0, 1)
            assertEquals(listOf(1L, 2L), updates.map { it.updateId })
            assertEquals(null, updates[1].message)
            assertEquals("ok", updates[0].message?.userText())
        }
    }

    @Test
    fun emptyFormattedTextSendsNothingAndReturnsNull() = runBlocking {
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.Respond(200, """{"ok":true,"result":{"message_id":9}}""")
        }.use { server ->
            val api = TelegramApi(client, server.baseUrl)
            val id = api.sendMessage("123456:${"a".repeat(24)}", 1L, "   \n\t  ")
            assertNull(id)
            assertEquals(0, server.requests.size)
        }
    }

    @Test
    fun downloadFileRejectsOversizedFileInfoBeforeDownloading() = runBlocking {
        FakeChannelServer { req, _, _ ->
            if (req.path.endsWith("/getFile")) {
                FakeChannelServer.FakeAction.Respond(200, """{"ok":true,"result":{"file_id":"f1","file_size":9999,"file_path":"/photos/a.jpg"}}""")
            } else {
                FakeChannelServer.FakeAction.RespondBytes(200, ByteArray(10))
            }
        }.use { server ->
            val api = TelegramApi(client, server.baseUrl)
            val err = runCatching { api.downloadFile("123456:${"a".repeat(24)}", "f1", maxBytes = 100) }.exceptionOrNull()
            assertTrue(err is IOException)
            assertEquals(1, server.requests.size)
        }
    }

    @Test
    fun getUpdatesCancellableStopsPromptlyOnCancel() = runBlocking {
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.Respond(200, """{"ok":true,"result":[]}""", delayMs = 4_000L)
        }.use { server ->
            val api = TelegramApi(client, server.baseUrl)
            val startMs = System.currentTimeMillis()
            val job = launch {
                api.getUpdatesCancellable("123456:${"a".repeat(24)}", 0, timeoutSeconds = 30)
            }
            delay(150L)
            job.cancel()
            job.join()
            val elapsedMs = System.currentTimeMillis() - startMs
            assertTrue("Cancel must abort long poll promptly (took ${elapsedMs}ms)", elapsedMs < 2_000L)
            assertTrue(job.isCancelled)
        }
    }

    @Test
    fun sendPhotoUploadsMultipart() = runBlocking {
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.Respond(200, """{"ok":true,"result":{"message_id":7,"chat":{"id":1}}}""")
        }.use { server ->
            val api = TelegramApi(client, server.baseUrl)
            api.sendPhoto("123456:${"a".repeat(24)}", 1L, byteArrayOf(1, 2, 3), "cat.png", caption = "**hi**")
            val req = server.requests.single()
            assertTrue(req.headers["content-type"].orEmpty().startsWith("multipart/form-data"))
            assertTrue(req.body.contains("cat.png"))
            assertTrue(req.body.contains("hi"))
        }
    }
}
