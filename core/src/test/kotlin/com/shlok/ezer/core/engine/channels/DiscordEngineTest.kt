package com.shlok.ezer.core.engine.channels

import com.shlok.ezer.core.run.ChannelRejection
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DiscordEngineTest {

    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .build()

    @Test
    fun tokenSanitizeAndFormatValidation() {
        assertEquals("abc", DiscordApi.sanitizeToken("  \"Bot abc\"  "))
        val valid = "${"a".repeat(20)}.${"b".repeat(6)}.${"c".repeat(27)}"
        assertTrue(DiscordApi.isValidTokenFormat("Bot $valid"))
        assertFalse(DiscordApi.isValidTokenFormat("short.token"))
        assertFalse(DiscordApi.isValidTokenFormat("a.b.c"))
    }

    @Test
    fun snowflakeOrderComparesLengthThenText() {
        val u = DiscordUser("1", "u")
        val list = listOf(
            DiscordMessage("100", "c", author = u),
            DiscordMessage("99", "c", author = u),
            DiscordMessage("10", "c", author = u),
        ).sortedWith(DiscordApi.SNOWFLAKE_ORDER)
        assertEquals(listOf("10", "99", "100"), list.map { it.id })
    }

    @Test
    fun sendMessageAlwaysIncludesEmptyAllowedMentionsParseList() = runBlocking {
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.Respond(200, """{"id":"m1"}""")
        }.use { server ->
            val api = DiscordApi(client, server.baseUrl)
            val id = api.sendMessage("Bot tok123", "ch1", "hello @everyone @here", replyToMessageId = "r1")
            assertEquals("m1", id)
            assertEquals(1, server.requests.size)
            val body = Json.parseToJsonElement(server.requests[0].body).jsonObject
            val am = body["allowed_mentions"]!!.jsonObject
            val parse = am["parse"]!!.jsonArray
            assertEquals(1, parse.size)
            assertEquals("users", parse[0].jsonPrimitive.content)
            assertEquals("true", am["replied_user"]!!.jsonPrimitive.content)
            val ref = body["message_reference"]!!.jsonObject
            assertEquals("r1", ref["message_id"]!!.jsonPrimitive.content)
            assertEquals("false", ref["fail_if_not_exists"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun sendMessageNeverGoesOutTwiceWhenConnectionDropsAfterPost() = runBlocking {
        val hits = AtomicInteger(0)
        FakeChannelServer { _, _, _ ->
            val n = hits.incrementAndGet()
            if (n == 1) FakeChannelServer.FakeAction.Respond(200, """{"id":"warm"}""")
            else FakeChannelServer.FakeAction.DropAfterRequest()
        }.use { server ->
            val api = DiscordApi(client, server.baseUrl)
            // Warm up keep-alive pool first.
            api.sendMessage("tok", "ch1", "warmup")
            val beforeDrop = hits.get()
            var threw = false
            try {
                api.sendMessage("tok", "ch1", "do not duplicate")
            } catch (_: IOException) {
                threw = true
            }
            assertTrue("Expected IOException on dropped connection", threw)
            assertEquals("POST must reach server exactly once", beforeDrop + 1, hits.get())
        }
    }

    @Test
    fun rateLimit429RetriesOnceThenFails() = runBlocking {
        val hits = AtomicInteger(0)
        FakeChannelServer { _, _, _ ->
            hits.incrementAndGet()
            FakeChannelServer.FakeAction.Respond(429, """{"retry_after":0.01}""")
        }.use { server ->
            val api = DiscordApi(client, server.baseUrl)
            var thrown: DiscordApiException? = null
            try {
                api.sendMessage("tok", "ch1", "hi")
            } catch (e: DiscordApiException) {
                thrown = e
            }
            assertNotNull(thrown)
            assertEquals(429, thrown!!.httpCode)
            assertEquals(2, hits.get())
        }
    }

    @Test
    fun auth401ThrowsAuthExceptionAnd403ThrowsApiException() = runBlocking {
        FakeChannelServer { req, _, _ ->
            if (req.path.contains("ch401")) FakeChannelServer.FakeAction.Respond(401, """{"message":"unauth"}""")
            else FakeChannelServer.FakeAction.Respond(403, """{"code":50013,"message":"missing perms"}""")
        }.use { server ->
            val api = DiscordApi(client, server.baseUrl)
            val authFailed = runCatching { api.sendMessage("secret-tok", "ch401", "hi") }.exceptionOrNull()
            assertTrue(authFailed is DiscordAuthException)
            assertFalse(authFailed!!.message.orEmpty().contains("secret-tok"))

            val apiFailed = runCatching { api.sendMessage("tok", "ch403", "hi") }.exceptionOrNull()
            assertTrue(apiFailed is DiscordApiException)
            assertEquals(403, (apiFailed as DiscordApiException).httpCode)
            assertEquals(50013, apiFailed.apiCode)
        }
    }

    @Test
    fun serverError500OnSendThrowsUncertainIoException() = runBlocking {
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.Respond(500, """{"message":"boom"}""")
        }.use { server ->
            val api = DiscordApi(client, server.baseUrl)
            val err = runCatching { api.sendMessage("tok", "ch1", "hi") }.exceptionOrNull()
            assertTrue(err is IOException)
            assertFalse("500 on send must be Uncertain, not DiscordApiException", err is DiscordApiException)
        }
    }

    @Test
    fun downloadAttachmentSendsNoAuthorizationAndEnforcesMaxBytes() = runBlocking {
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.RespondBytes(200, ByteArray(1024) { 1 })
        }.use { server ->
            val api = DiscordApi(client, server.baseUrl)
            val okBytes = api.downloadAttachment("${server.baseUrl}/file.png", maxBytes = 2048)
            assertEquals(1024, okBytes.size)
            assertNull(server.requests[0].headers["authorization"])

            val tooBig = runCatching {
                api.downloadAttachment("${server.baseUrl}/big.png", maxBytes = 512)
            }.exceptionOrNull()
            assertTrue(tooBig is IOException)
        }
    }

    @Test
    fun oneUnreadableMessageDoesNotEndTheSearch() = runBlocking {
        fun message(id: String) = """{"id":"$id","channel_id":"c1","author":{"id":"u1","username":"a"}}"""
        FakeChannelServer { req, _, _ ->
            FakeChannelServer.FakeAction.Respond(200, when {
                req.path.contains("after=9&") -> """[${message("10")},{"id":"11"}]"""
                req.path.contains("after=11&") -> """[${message("12")}]"""
                else -> "[]"
            })
        }.use { server ->
            assertEquals(listOf("10", "12"), DiscordApi(client, server.baseUrl).messagesAfter("tok", "c1", "9", limit = 2).map { it.id })
        }
    }

    @Test
    fun aRefusalAfterTheFirstPartIsNotACleanRefusal() = runBlocking {
        val hits = AtomicInteger(0)
        FakeChannelServer { _, _, _ ->
            if (hits.incrementAndGet() == 1) FakeChannelServer.FakeAction.Respond(200, """{"id":"1"}""")
            else FakeChannelServer.FakeAction.Respond(403, """{"code":50013}""")
        }.use { server ->
            val err = runCatching { DiscordApi(client, server.baseUrl).sendMessage("tok", "c1", "word ".repeat(600)) }.exceptionOrNull()
            assertTrue("$err", err is IOException && err !is ChannelRejection)
            assertTrue(err!!.message.orEmpty().startsWith("Only the first 1 of 2 parts arrived"))
        }
    }

    @Test
    fun messagesAfterPaginatesAndSortsOldestFirst() = runBlocking {
        FakeChannelServer { req, _, _ ->
            when {
                req.path.contains("after=0") -> FakeChannelServer.FakeAction.Respond(
                    200,
                    """[{"id":"100","channel_id":"c1","author":{"id":"u1","username":"a"},"content":"m2"},{"id":"99","channel_id":"c1","author":{"id":"u1","username":"a"},"content":"m1"}]""",
                )
                req.path.contains("after=100") -> FakeChannelServer.FakeAction.Respond(
                    200,
                    """[{"id":"101","channel_id":"c1","author":{"id":"u1","username":"a"},"content":"m3"}]""",
                )
                else -> FakeChannelServer.FakeAction.Respond(200, "[]")
            }
        }.use { server ->
            val api = DiscordApi(client, server.baseUrl)
            val msgs = api.messagesAfter("tok", "c1", afterId = "0", limit = 2)
            assertEquals(listOf("99", "100", "101"), msgs.map { it.id })
            assertEquals(2, server.requests.size)
        }
    }

    @Test
    fun sendPhotoUploadsMultipartWithSafeMentions() = runBlocking {
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.Respond(200, """{"id":"p1"}""")
        }.use { server ->
            val api = DiscordApi(client, server.baseUrl)
            val raw = api.sendPhoto("tok", "c1", byteArrayOf(1, 2, 3, 4), "pic.png", caption = "hello @everyone", replyToMessageId = "r9")
            assertTrue(raw.contains("p1"))
            val req = server.requests.single()
            assertTrue(req.headers["content-type"].orEmpty().startsWith("multipart/form-data"))
            assertTrue(req.body.contains("payload_json"))
            assertTrue(req.body.contains("files[0]"))
            assertTrue(req.body.contains(""""parse":["users"]"""))
            assertTrue(req.body.contains("pic.png"))
        }
    }
}
