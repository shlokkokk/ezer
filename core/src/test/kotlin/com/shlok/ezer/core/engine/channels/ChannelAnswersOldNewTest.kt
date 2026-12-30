package com.shlok.ezer.core.engine.channels

import com.shlok.ezer.core.run.sendOutcomeOf
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.cap.discord.DiscordApi as OldDiscord
import com.shlok.ezer.core.cap.discord.DiscordAuthException as OldDiscordAuth
import com.shlok.ezer.core.cap.slack.SlackApi as OldSlack
import com.shlok.ezer.core.cap.slack.SlackAuthException as OldSlackAuth
import com.shlok.ezer.core.cap.telegram.isRevokedToken as oldRevoked
import com.shlok.ezer.core.cap.telegram.TelegramApi as OldTelegram

/** Every request of every chat service against every kind of answer, once through the old and once through the new client. */
class ChannelAnswersOldNewTest {
    private val http = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()
    private val slackToken = "xoxb-1234567890-1234567890-abcdefghij"
    private val discordToken = "${"a".repeat(24)}.${"b".repeat(6)}.${"c".repeat(27)}"
    private val telegramToken = "123456789:${"t".repeat(35)}"
    private val long = "word ".repeat(1_700)
    private val picture = byteArrayOf(1, 2, 3)

    private class Api(val old: suspend (String) -> Any?, val new: suspend (String) -> Any?)

    private val calls: Map<String, Api> = mapOf(
        "telegram me" to Api({ OldTelegram(http, it).getMe(telegramToken) }, { TelegramApi(http, it).getMe(telegramToken) }),
        "telegram webhook" to Api({ OldTelegram(http, it).deleteWebhook(telegramToken) }, { TelegramApi(http, it).deleteWebhook(telegramToken) }),
        "telegram updates" to Api({ OldTelegram(http, it).getUpdatesCancellable(telegramToken, 5, 0) }, { TelegramApi(http, it).getUpdatesCancellable(telegramToken, 5, 0) }),
        "telegram text" to Api({ OldTelegram(http, it).sendMessage(telegramToken, 7, "Hi **you** <b>") }, { TelegramApi(http, it).sendMessage(telegramToken, 7, "Hi **you** <b>") }),
        "telegram long" to Api({ OldTelegram(http, it).sendMessage(telegramToken, 7, long) }, { TelegramApi(http, it).sendMessage(telegramToken, 7, long) }),
        "telegram delete" to Api({ OldTelegram(http, it).deleteMessage(telegramToken, 7, 8) }, { TelegramApi(http, it).deleteMessage(telegramToken, 7, 8) }),
        "telegram photo" to Api({ OldTelegram(http, it).sendPhoto(telegramToken, 7, picture, "a.png", "c") }, { TelegramApi(http, it).sendPhoto(telegramToken, 7, picture, "a.png", "c") }),
        "discord me" to Api({ OldDiscord(http, it).getCurrentUser(discordToken) }, { DiscordApi(http, it).getCurrentUser(discordToken) }),
        "discord app" to Api({ OldDiscord(http, it).getCurrentApplication(discordToken) }, { DiscordApi(http, it).getCurrentApplication(discordToken) }),
        "discord history" to Api({ OldDiscord(http, it).messagesAfter(discordToken, "c", "5") }, { DiscordApi(http, it).messagesAfter(discordToken, "c", "5") }),
        "discord text" to Api({ OldDiscord(http, it).sendMessage(discordToken, "c", "Hi @everyone", "4") }, { DiscordApi(http, it).sendMessage(discordToken, "c", "Hi @everyone", "4") }),
        "discord empty" to Api({ OldDiscord(http, it).sendMessage(discordToken, "c", "") }, { DiscordApi(http, it).sendMessage(discordToken, "c", "") }),
        "discord long" to Api({ OldDiscord(http, it).sendMessage(discordToken, "c", long) }, { DiscordApi(http, it).sendMessage(discordToken, "c", long) }),
        "discord delete" to Api({ OldDiscord(http, it).deleteMessage(discordToken, "c", "4") }, { DiscordApi(http, it).deleteMessage(discordToken, "c", "4") }),
        "discord photo" to Api({ OldDiscord(http, it).sendPhoto(discordToken, "c", picture, "a.gif", "c", "4") }, { DiscordApi(http, it).sendPhoto(discordToken, "c", picture, "a.gif", "c", "4") }),
        "slack me" to Api({ OldSlack(http, it).authTest(slackToken) }, { SlackApi(http, it).authTest(slackToken) }),
        "slack socket" to Api({ OldSlack(http, it).openSocketConnection(slackToken) }, { SlackApi(http, it).openSocketConnection(slackToken) }),
        "slack history" to Api({ OldSlack(http, it).historyAfter(slackToken, "D", "1.5") }, { SlackApi(http, it).historyAfter(slackToken, "D", "1.5") }),
        "slack text" to Api({ OldSlack(http, it).postMessage(slackToken, "D", "Hi *you* [a](https://b.c)", "1.0") }, { SlackApi(http, it).postMessage(slackToken, "D", "Hi *you* [a](https://b.c)", "1.0") }),
        "slack long" to Api({ OldSlack(http, it).postMessage(slackToken, "D", long) }, { SlackApi(http, it).postMessage(slackToken, "D", long) }),
        "slack delete" to Api({ OldSlack(http, it).deleteMessage(slackToken, "D", "1.0") }, { SlackApi(http, it).deleteMessage(slackToken, "D", "1.0") }),
        "slack photo" to Api({ OldSlack(http, it).uploadImage(slackToken, "D", picture, "a b.png", "c", "1.0"); Unit }, { SlackApi(http, it).uploadImage(slackToken, "D", picture, "a b.png", "c", "1.0") }),
    )

    private fun good(service: String, path: String, base: String): String = when {
        service == "telegram" && "getUpdates" in path -> """{"ok":true,"result":[{"update_id":6,"message":{"message_id":1,"chat":{"id":7,"type":"private"},"text":"yo","from":{"id":3,"first_name":"A"}}}]}"""
        service == "telegram" && ("Webhook" in path || "deleteMessage" in path) -> """{"ok":true,"result":true}"""
        service == "telegram" -> """{"ok":true,"result":{"id":3,"username":"b","first_name":"B","message_id":42,"chat":{"id":7,"type":"private"}}}"""
        service == "discord" && "after=" in path -> """[{"id":"9","channel_id":"c","author":{"id":"1","username":"a"},"content":"x"},{"id":"10","channel_id":"c","author":{"id":"1","username":"a"},"content":"y"},{"id":"4","channel_id":"c","author":{"id":"1","username":"a"},"content":"seen"},{"id":"5","channel_id":"c","author":{"id":"1","username":"a"},"content":"seen"}]"""
        service == "discord" -> """{"id":"11","username":"b","name":"n","flags":4}"""
        "history" in path -> """{"ok":true,"messages":[{"type":"message","user":"U","ts":"3.0","text":"b"},{"type":"message","user":"U","ts":"1.5","text":"seen"},{"type":"message","user":"U","ts":"1.2","text":"older"},{"type":"message","user":"U","ts":"2.0","text":"a","client_msg_id":"m"},{"type":"message","bot_id":"B","user":"U","ts":"2.5"}]}"""
        else -> """{"ok":true,"ts":"5.0","url":"wss://x","user_id":"U","team_id":"T","upload_url":"$base/upload","file_id":"F"}"""
    }

    /** Answers of the nth request. */
    private fun answers(service: String, base: () -> String): Map<String, (Int, String) -> MockResponse> {
        fun ok(path: String) = MockResponse().setBody(good(service, path, base()))
        val refusal = when (service) { "telegram" -> """{"ok":false,"error_code":400,"description":"Bad Request"}"""; "discord" -> """{"code":50007,"message":"Cannot send"}"""; else -> """{"ok":false,"error":"channel_not_found"}""" }
        return mapOf(
            "good" to { _, path -> ok(path) },
            "html" to { _, _ -> MockResponse().setBody("<html>Sign in</html>") },
            "refused" to { _, _ -> MockResponse().setResponseCode(if (service == "slack") 200 else 400).setBody(refusal) },
            "token" to { _, _ -> MockResponse().setResponseCode(401).setBody("""{"ok":false,"error_code":401,"description":"Unauthorized"}""") },
            "forbidden" to { _, _ -> MockResponse().setResponseCode(403).setBody(refusal) },
            "token without words" to { _, _ -> MockResponse().setResponseCode(401).setBody("") },
            "gone without words" to { _, _ -> MockResponse().setResponseCode(404).setBody("<html>Not found</html>") },
            "broken" to { _, _ -> MockResponse().setResponseCode(502).setBody("<html>Bad gateway</html>") },
            "second fails" to { n, path -> if (n == 0) ok(path) else MockResponse().setResponseCode(400).setBody(refusal) },
        )
    }

    private data class Seen(val end: String, val requests: List<String>, val error: Throwable?)

    private fun run(api: suspend (String) -> Any?, service: String, kind: String): Seen = MockWebServer().use { server ->
        val seen = ArrayList<String>()
        lateinit var base: String
        val answer = answers(service) { base }.getValue(kind)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = synchronized(seen) {
                val body = request.body.readUtf8().let { if (request.getHeader("Content-Type").orEmpty().startsWith("application/x-www-form-urlencoded")) it.replace("%20", "+") else it }
                // Order of fields, and parts of a form that are split at another place, are no difference.
                val said = runCatching { Json.parseToJsonElement(body).toString().toCharArray().sorted().joinToString("") }.getOrDefault(body.lines().filter { l -> l.isNotBlank() && !l.startsWith("--") && !l.startsWith("Content-") }.joinToString("|"))
                seen += "${request.method} ${request.path!!.substringBefore('?')} ${request.getHeader("Authorization")} $said"
                answer(seen.size - 1, request.path!!)
            }
        }
        server.start()
        base = server.url("/").toString().trimEnd('/')
        runBlocking {
            val r = runCatching { api(base) }
            val e = r.exceptionOrNull()
            Seen(e?.let { "fails ${sendOutcomeOf(it)}${if (tokenGone(it)) ", token gone" else ""}" } ?: "gives ${plain(r.getOrNull())}", seen.toList(), e)
        }
    }

    /** What the app looks at before it unlinks the bot. */
    private fun tokenGone(e: Throwable) = e.isRevokedToken() || e.oldRevoked() || e is DiscordAuthException || e is OldDiscordAuth || e is SlackAuthException || e is OldSlackAuth

    private fun plain(value: Any?) = when (value) { is Unit, null -> "nothing"; is String, is Long -> value.toString(); else -> value.toString().substringAfter('(', value.toString()) }

    @Test(timeout = 60_000) fun everyAnswerIsTakenAsBefore() {
        val different = ArrayList<String>()
        for ((name, api) in calls) for (kind in answers("slack") { "" }.keys) {
            val service = name.substringBefore(' ')
            val (old, new) = run(api.old, service, kind) to run(api.new, service, kind)
            for (e in listOfNotNull(new.error)) assertFalse("$name $kind ${e.message}", listOf(slackToken, discordToken, telegramToken).any { it in e.message.orEmpty() })
            if (old.requests != new.requests && "$name asks" !in CHANGED) different += "$name $kind\n  old ${old.requests.map { it.take(300) }}\n  new ${new.requests.map { it.take(300) }}"
            if (old.end != new.end && "$name $kind" !in CHANGED) different += "$name $kind\n  old ${old.end} ${old.error}\n  new ${new.end} ${new.error}"
        }
        assertTrue(different.joinToString("\n"), different.isEmpty())
    }

    private companion object {
        /** What is asked in other words, and ends that no longer lead to a second message. */
        val CHANGED = setOf(
            // The new client names the kind of updates it wants, and sends an empty body where the old one sent "{}".
            "telegram webhook asks", "telegram updates asks", "slack me asks", "slack socket asks",
            // The first part is there, so the whole text must not be sent again.
            "telegram long second fails", "discord long second fails", "slack long second fails",
            // After a server error the message may be there.
            "discord text broken", "discord empty broken", "discord long broken", "discord photo broken",
        )
    }
}
