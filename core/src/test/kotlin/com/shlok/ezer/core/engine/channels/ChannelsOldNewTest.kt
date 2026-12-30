package com.shlok.ezer.core.engine.channels

import com.shlok.ezer.core.cap.discord.DiscordApi as OldDiscordApi
import com.shlok.ezer.core.cap.slack.SlackApi as OldSlackApi
import com.shlok.ezer.core.cap.slack.slackTsAfter as oldSlackTsAfter
import com.shlok.ezer.core.cap.telegram.TelegramAccount as OldTelegramAccount
import com.shlok.ezer.core.cap.telegram.TelegramApi as OldTelegramApi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Compares old (core.cap.*) and new (core.engine.channels.*) implementations side-by-side:
 * - pure helper outputs over fixed-seed inputs
 * - exact HTTP requests sent to a local fake server for the same messages
 */
class ChannelsOldNewTest {

    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .build()

    @Test
    fun fixedSeedPureHelpersMatchOldAndNew() {
        val rng = Random(70708)
        repeat(80) {
            val dTok = "  \"Bot ${"a".repeat(rng.nextInt(15, 25))}.${"b".repeat(rng.nextInt(2, 6))}.${"c".repeat(rng.nextInt(15, 25))}\"  "
            assertEquals(OldDiscordApi.sanitizeToken(dTok), DiscordApi.sanitizeToken(dTok))
            assertEquals(OldDiscordApi.isValidTokenFormat(dTok), DiscordApi.isValidTokenFormat(dTok))

            val sTok = "Bearer xoxb-${"x".repeat(rng.nextInt(15, 25))}"
            assertEquals(OldSlackApi.sanitizeToken(sTok), SlackApi.sanitizeToken(sTok))
            assertEquals(OldSlackApi.isValidBotTokenFormat(sTok), SlackApi.isValidBotTokenFormat(sTok))

            val ts1 = "1700000000.${rng.nextInt(0, 999999).toString().padStart(6, '0')}"
            val ts2 = "1700000000.${rng.nextInt(0, 999999).toString().padStart(6, '0')}"
            assertEquals(oldSlackTsAfter(ts1, ts2), slackTsAfter(ts1, ts2))

            val tTok = if (rng.nextBoolean()) "bot${rng.nextInt(10000, 999999)}:${"t".repeat(rng.nextInt(15, 25))}" else "botHello"
            assertEquals(OldTelegramApi.sanitizeToken(tTok), TelegramApi.sanitizeToken(tTok))
            assertEquals(OldTelegramApi.isValidTokenFormat(tTok), TelegramApi.isValidTokenFormat(tTok))
        }
        assertEquals(OldSlackApi.AUTH_ERRORS, SlackApi.AUTH_ERRORS)
        assertEquals(OldDiscordApi.MAX_MESSAGE_CHARS, DiscordApi.MAX_MESSAGE_CHARS)
        assertEquals(OldSlackApi.MAX_MESSAGE_CHARS, SlackApi.MAX_MESSAGE_CHARS)
        assertEquals(OldTelegramApi.MAX_MESSAGE_CHARS, TelegramApi.MAX_MESSAGE_CHARS)
        assertEquals(OldTelegramApi.MAX_CAPTION_CHARS, TelegramApi.MAX_CAPTION_CHARS)
    }

    @Test
    fun linksAndTheSlackSetupFileAreTheSame() {
        assertEquals(Json.parseToJsonElement(OldSlackApi.appManifestJson()), Json.parseToJsonElement(SlackApi.appManifestJson()))
        assertEquals(OldSlackApi.dmDeepLink("T1", " U1 "), SlackApi.dmDeepLink("T1", " U1 "))
        assertEquals(OldSlackApi.dmDeepLink("", "U1"), SlackApi.dmDeepLink("", "U1"))
        assertEquals(OldDiscordApi.botInviteUrl("42"), DiscordApi.botInviteUrl("42"))
        assertEquals(OldDiscordApi.dmProfileUrl("42"), DiscordApi.dmProfileUrl("42"))
        assertEquals(OldSlackApi.APPS_PORTAL_URL, SlackApi.APPS_PORTAL_URL)
        assertEquals(OldDiscordApi.DEVELOPER_PORTAL_URL, DiscordApi.DEVELOPER_PORTAL_URL)
    }

    @Test
    fun sameMessagesProduceMatchingHttpRequestsAcrossOldAndNew() = runBlocking {
        // 1. Discord
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.Respond(200, """{"id":"1"}""")
        }.use { server ->
            OldDiscordApi(client, server.baseUrl).sendMessage("tok", "ch1", "hello @everyone", "r1")
            DiscordApi(client, server.baseUrl).sendMessage("tok", "ch1", "hello @everyone", "r1")
            assertEquals(2, server.requests.size)
            val oldReq = server.requests[0]
            val newReq = server.requests[1]
            assertEquals(oldReq.method, newReq.method)
            assertEquals(oldReq.path, newReq.path)
            assertEquals(oldReq.headers["authorization"], newReq.headers["authorization"])
            val oldJson = Json.parseToJsonElement(oldReq.body).jsonObject
            val newJson = Json.parseToJsonElement(newReq.body).jsonObject
            assertEquals(oldJson["content"], newJson["content"])
            assertEquals(oldJson["message_reference"], newJson["message_reference"])
            assertEquals(oldJson["allowed_mentions"], newJson["allowed_mentions"])
        }

        // 2. Slack
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.Respond(200, """{"ok":true,"ts":"10.1"}""")
        }.use { server ->
            OldSlackApi(client, server.baseUrl).postMessage("xoxb-${"a".repeat(20)}", "D1", "hello *world*", "1.0")
            SlackApi(client, server.baseUrl).postMessage("xoxb-${"a".repeat(20)}", "D1", "hello *world*", "1.0")
            assertEquals(2, server.requests.size)
            val oldReq = server.requests[0]
            val newReq = server.requests[1]
            assertEquals(oldReq.method, newReq.method)
            assertEquals(oldReq.path, newReq.path)
            assertEquals(oldReq.headers["authorization"], newReq.headers["authorization"])
            val oldJson = Json.parseToJsonElement(oldReq.body).jsonObject
            val newJson = Json.parseToJsonElement(newReq.body).jsonObject
            assertEquals(oldJson["channel"], newJson["channel"])
            assertEquals(oldJson["text"], newJson["text"])
            assertEquals(oldJson["thread_ts"], newJson["thread_ts"])
        }

        // 3. Telegram
        FakeChannelServer { _, _, _ ->
            FakeChannelServer.FakeAction.Respond(200, """{"ok":true,"result":{"message_id":42,"chat":{"id":7,"type":"private"}}}""")
        }.use { server ->
            val tok = "123456:${"a".repeat(24)}"
            OldTelegramApi(client, server.baseUrl).sendMessage(tok, 7L, "hello telegram")
            TelegramApi(client, server.baseUrl).sendMessage(tok, 7L, "hello telegram")
            assertEquals(2, server.requests.size)
            val oldReq = server.requests[0]
            val newReq = server.requests[1]
            assertEquals(oldReq.method, newReq.method)
            assertEquals(oldReq.path, newReq.path)
            val oldJson = Json.parseToJsonElement(oldReq.body).jsonObject
            val newJson = Json.parseToJsonElement(newReq.body).jsonObject
            assertEquals(oldJson["chat_id"]!!.jsonPrimitive.content, newJson["chat_id"]!!.jsonPrimitive.content)
            assertEquals(oldJson["text"], newJson["text"])
        }
    }

    @Test
    fun aSavedTelegramLinkIsReadByBoth() {
        val old = OldTelegramAccount("1:t", 1, "bot", "Bot", 2, 3, "me", null)
        val new = TelegramAccount("1:t", 1, "bot", "Bot", 2, 3, "me", null)
        assertEquals(Json.encodeToString(OldTelegramAccount.serializer(), old), Json.encodeToString(TelegramAccount.serializer(), new))
        assertEquals(new, Json.decodeFromString(TelegramAccount.serializer(), Json.encodeToString(OldTelegramAccount.serializer(), old)))
        assertEquals(old, Json.decodeFromString(OldTelegramAccount.serializer(), Json.encodeToString(TelegramAccount.serializer(), new)))
    }
}
