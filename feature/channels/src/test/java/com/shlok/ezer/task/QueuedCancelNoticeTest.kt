package com.shlok.ezer.task

import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.channels.TelegramAccount
import com.shlok.ezer.core.engine.channels.TelegramApi
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.DeliveryState
import com.shlok.ezer.core.engine.run.Outbox
import com.shlok.ezer.core.run.RunDeliveryIds
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.settings.KeyCipher
import com.shlok.ezer.telegram.TelegramChannel
import com.shlok.ezer.telegram.TelegramStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit

class QueuedCancelNoticeTest {
    @get:Rule val texts = EnglishStrings()
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var channel: TelegramChannel
    private lateinit var peer: ChannelPeer

    private val testAccount = TelegramAccount(
        botToken = "123456:ABCdefGHIjklMNOpqrsTUVwxyz",
        botId = 123456L,
        botUsername = "ezer_test_bot",
        botName = "Ezer",
        ownerUserId = 777L,
        ownerChatId = 777L,
        ownerUsername = "owner",
        ownerDisplayName = "Owner",
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val store = TelegramStore(tmp.newFolder("tg"), object : KeyCipher {
            override fun encrypt(plain: ByteArray): ByteArray = plain
            override fun decrypt(cipher: ByteArray): ByteArray = cipher
        })
        store.saveAccount(testAccount)
        store.setEnabled(true)
        peer = store.messagePeer(testAccount)!!
        channel = TelegramChannel(store, TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/')), log = {})
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    
    private fun request(what: String): RecordedRequest =
        checkNotNull(server.takeRequest(10, TimeUnit.SECONDS)) { "no $what request reached Telegram" }

    private fun RecordedRequest.messageId() = Json.parseToJsonElement(body.readUtf8()).jsonObject["message_id"]!!.jsonPrimitive.long

    @Test
    fun `a task cancelled while queued owes the channel a stopped result carrying its run key`() {
        val owed = queuedCancelDelivery(ChannelPeer("telegram", "owner", "c1"), "run-7", "c1")

        assertEquals(TaskService.resultDelivery("result:run-7", "c1", TaskState.Cancelled, null), owed)
        assertEquals("Task stopped", owed.title)
        assertEquals("You stopped this task", owed.text)
        assertEquals(RunDeliveryIds.runKey(Delivery.Notice(RunDeliveryIds.accepted("run-7"), "c1", "")), RunDeliveryIds.runKey(owed))
    }

    @Test
    fun `the stopped result deletes that task's own placeholder and leaves the earlier task's alone`() = runBlocking {
        fun sent(id: Int) = MockResponse().setBody("""{"ok":true,"result":{"message_id":$id,"chat":{"id":777,"type":"private"}}}""")
        fun deleted() = MockResponse().setBody("""{"ok":true,"result":true}""")
        val outbox = Outbox()
        val thinking = "Ezer thinking…"

        server.enqueue(sent(101)); server.enqueue(sent(102))
        outbox.deliver(channel, peer, Delivery.Notice(RunDeliveryIds.accepted("run-1"), peer.threadId, thinking))
        outbox.deliver(channel, peer, Delivery.Notice(RunDeliveryIds.accepted("run-2"), peer.threadId, thinking))
        request("first accepted"); request("second accepted")

        server.enqueue(sent(103)); server.enqueue(deleted())
        assertEquals(DeliveryState.Delivered, outbox.deliver(channel, peer, queuedCancelDelivery(peer, "run-2", peer.threadId)).state)
        val result = request("stopped result")
        assertTrue(result.path!!, result.path!!.endsWith("/sendMessage"))
        assertEquals("You stopped this task", Json.parseToJsonElement(result.body.readUtf8()).jsonObject["text"]!!.jsonPrimitive.content)
        val delete = request("placeholder delete")
        assertTrue(delete.path!!, delete.path!!.endsWith("/deleteMessage"))
        assertEquals(102L, delete.messageId())

        server.enqueue(sent(104)); server.enqueue(deleted())
        outbox.deliver(channel, peer, Delivery.Result(RunDeliveryIds.result("run-1"), peer.threadId, "all set"))
        request("first task's result")
        assertEquals(101L, request("first task's placeholder delete").messageId())
    }
}
