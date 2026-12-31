package com.shlok.ezer.discord

import com.shlok.ezer.channel.SavedChannelImage
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.core.engine.channels.DiscordApi
import com.shlok.ezer.core.engine.channels.DiscordAttachment
import com.shlok.ezer.core.engine.channels.DiscordMessage
import com.shlok.ezer.core.engine.channels.DiscordReferencedMessage
import com.shlok.ezer.core.engine.channels.DiscordUser
import com.shlok.ezer.core.run.ChannelInput
import com.shlok.ezer.core.run.ChannelInputSink
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.RunDeliveryIds
import com.shlok.ezer.core.run.SendOutcome
import com.shlok.ezer.channel.ChannelGroupPolicy
import com.shlok.ezer.channel.groupPeer
import com.shlok.ezer.settings.KeyCipher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class DiscordStoreAndChannelTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val texts = com.shlok.ezer.strings.EnglishStrings()

    private val passthroughCipher = object : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(data: ByteArray) = data
    }

    private val owner = DiscordUser("owner1", "alice")
    private val peer = ChannelPeer(DiscordChannel.ID, "owner1", "dm1")

    private fun sampleAccount() = DiscordAccount(
        botToken = "token",
        botUserId = "bot1",
        botUsername = "ezer_bot",
        botDisplayName = "Ezer",
        applicationId = "app1",
        ownerUserId = "owner1",
        ownerUsername = "alice",
        dmChannelId = "dm1",
        enabled = true,
    )

    private fun images(fail: Boolean) = object : DiscordImages {
        override suspend fun saveIncoming(message: DiscordMessage, peer: ChannelPeer, maxBytes: Long): List<SavedChannelImage> =
            if (fail) throw IOException("too large") else listOf(SavedChannelImage("/workspace/inbox/discord_${message.id}.png", 10L))
        override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = false
        override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = ByteArray(0)
    }

    private class Harness(val store: DiscordStore, val channel: DiscordChannel) {
        val received = mutableListOf<ChannelInput>()
        val notices = mutableListOf<Delivery.Notice>()
    }

    
    private fun everyImageSaved() = object : DiscordImages {
        override suspend fun saveIncoming(message: DiscordMessage, peer: ChannelPeer, maxBytes: Long): List<SavedChannelImage> =
            message.imageAttachments().mapIndexed { index, _ -> SavedChannelImage("/workspace/inbox/discord_${message.id}_$index.png", 10L) }
        override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = false
        override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = ByteArray(0)
    }

    private fun harness(
        ask: Delivery.Ask? = null,
        failImages: Boolean = false,
        save: DiscordImages = images(failImages),
        asks: (String) -> Delivery.Ask? = { ask },
    ): Harness {
        val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
        lateinit var h: Harness
        val channel = DiscordChannel(
            DiscordApi(OkHttpClient()), store, save, { 1024L }, { "images failed" },
            activeAsk = asks,
            reportImageFailure = { _, notice -> h.notices += notice },
        )
        h = Harness(store, channel)
        channel.start(ChannelInputSink { h.received += it })
        return h
    }

    private fun dm(id: String, text: String, quote: String? = null, image: Boolean = false) = DiscordMessage(
        id = id,
        channelId = "dm1",
        author = owner,
        content = text,
        attachments = if (image) listOf(DiscordAttachment("a$id", "photo.png", 10L, "https://cdn.example/photo.png", contentType = "image/png")) else emptyList(),
        referencedMessage = quote?.let { DiscordReferencedMessage("q$id", it) },
    )

    @Test fun storePersistsAccountUnlockChecksAndDeduplicatesMessages() {
        val dir = tmp.newFolder()
        val store = DiscordStore(dir, passthroughCipher)
        assertNull(store.current())
        assertFalse(store.canUnlock(peer))

        store.saveAccount(sampleAccount())
        assertTrue(store.isOwner("owner1", "dm1"))
        assertFalse(store.isOwner("other", "dm1"))
        assertFalse(store.isOwner("owner1", "other_dm"))

        assertTrue(store.canUnlock(peer))
        assertFalse(store.canUnlock(null))
        assertFalse(store.canUnlock(ChannelPeer(DiscordChannel.ID, "owner1", "other_dm")))
        assertFalse(store.canUnlock(ChannelPeer(DiscordChannel.ID, "owner1", "dm1", group = "G1")))
        assertFalse(store.canUnlock(ChannelPeer(DiscordChannel.ID, "other", "dm1")))
        assertFalse(store.canUnlock(ChannelPeer("slack", "owner1", "dm1")))

        assertNotNull(store.journal("m1", peer, "hello"))
        assertNull(store.journal("m1", peer, "hello"))
        store.acknowledge("m1")
        assertTrue(store.hasMessage("m1"))

        val reloaded = DiscordStore(dir, passthroughCipher)
        assertNotNull(reloaded.current())
        assertTrue(reloaded.canUnlock(peer))
        assertTrue(reloaded.hasMessage("m1"))

        reloaded.setEnabled(false)
        assertFalse(reloaded.canUnlock(peer))

        reloaded.clear()
        assertFalse(reloaded.canUnlock(peer))
    }

    @Test fun leftoverPerChannelGrantFileIsRemovedOnOpen() {
        val dir = tmp.newFolder()
        val grantFile = File(dir, "unlock.json").apply { writeText("""{"allowed":true}""") }
        DiscordStore(dir, passthroughCipher)
        assertFalse(grantFile.exists())
    }

    @Test fun channelFiltersNonOwnerAndRoutesQuotedAndStopMessages() = runTest {
        val h = harness()
        h.channel.handleIncoming(DiscordMessage("m1", "dm1", null, DiscordUser("stranger", "bob"), "hello"))
        h.channel.handleIncoming(DiscordMessage("m2", "dm1", "guild1", owner, "hello"))
        h.channel.handleIncoming(dm("m3", "!pair ABC123"))
        assertTrue(h.received.isEmpty())

        h.channel.handleIncoming(dm("m4", "summarize this", quote = "old text"))
        h.channel.handleIncoming(dm("m4", "summarize this"))
        h.channel.handleIncoming(dm("m5", "/stop"))

        assertEquals(2, h.received.size)
        assertEquals("> old text\n\nsummarize this", (h.received[0] as ChannelInput.Text).text)
        assertEquals("/stop", (h.received[1] as ChannelInput.Text).text)
    }

    
    @Test fun replyWhileAskIsOpenCarriesAskIdExceptBareStop() = runTest {
        val h = harness(ask = Delivery.Ask("d1", "dm1", "ask-1", Delivery.Ask.Kind.Input, "Which one?"))
        h.channel.handleIncoming(dm("m1", "the blue one"))
        h.channel.handleIncoming(dm("m2", "stop"))
        h.channel.handleIncoming(dm("m3", "stop", quote = "Which one?"))
        h.channel.handleIncoming(dm("m4", "this", image = true))

        val texts = h.received.map { it as ChannelInput.Text }
        assertEquals(listOf("ask-1", null, "ask-1", "ask-1"), texts.map { it.replyToAskId })
        assertEquals(listOf(false, false, false, true), texts.map { it.requireMatchingAsk })
    }

    @Test fun confirmAskIsNotAnsweredByChat() = runTest {
        val h = harness(ask = Delivery.Ask("d1", "dm1", "ask-1", Delivery.Ask.Kind.Confirm, "Pay?"))
        h.channel.handleIncoming(dm("m1", "yes"))
        assertNull((h.received.single() as ChannelInput.Text).replyToAskId)
    }

    
    @Test fun imageFailureSendsNoticeAndNeverStartsTask() = runTest {
        val h = harness(failImages = true)
        h.channel.handleIncoming(dm("m1", "look at this", image = true))

        assertTrue(h.received.isEmpty())
        assertEquals("images failed", h.notices.single().text)
        assertTrue(h.store.hasMessage("m1"))
        assertTrue(h.store.pending().isEmpty())
    }

    
    @Test fun unsupportedAttachmentSendsNoticeAndNeverStartsTask() = runTest {
        val h = harness()
        val file = DiscordAttachment("f1", "report.pdf", 10L, "https://cdn.example/report.pdf", contentType = "application/pdf")
        h.channel.handleIncoming(dm("m1", "summarize this").copy(attachments = listOf(file)))

        assertTrue(h.received.isEmpty())
        assertEquals("Ezer can’t handle this kind of message yet. Please send text or images.", h.notices.single().text)
        assertTrue(h.store.pending().isEmpty())
    }

    
    @Test fun imagesMixedWithAnotherFileStillStartTheTaskAndNoticeTheFile() = runTest {
        val h = harness(save = everyImageSaved())
        val photo = DiscordAttachment("p1", "photo.png", 10L, "https://cdn.example/photo.png", contentType = "image/png")
        val shot = DiscordAttachment("p2", "shot.png", 10L, "https://cdn.example/shot.png", contentType = "image/png")
        val pdf = DiscordAttachment("f1", "report.pdf", 10L, "https://cdn.example/report.pdf", contentType = "application/pdf")
        val message = dm("m1", "look at these").copy(attachments = listOf(photo, shot, pdf))

        h.channel.handleIncoming(message)

        val task = h.received.single() as ChannelInput.Text
        assertEquals("look at these\nAttachment: /workspace/inbox/discord_m1_0.png (10 B)\nAttachment: /workspace/inbox/discord_m1_1.png (10 B)", task.text)
        assertEquals("Ezer can’t handle this kind of message yet. Please send text or images.", h.notices.single().text)
        assertEquals("m1", h.store.catchUpCursor())

        h.channel.acknowledge("m1")
        h.channel.handleIncoming(message)
        assertEquals(1, h.received.size)
        assertEquals(1, h.notices.size)
    }

    
    @Test fun mixedMessageIsReplayedTogetherWithItsNotice() = runTest {
        val h = harness()
        val photo = DiscordAttachment("p1", "photo.png", 10L, "https://cdn.example/photo.png", contentType = "image/png")
        val pdf = DiscordAttachment("f1", "report.pdf", 10L, "https://cdn.example/report.pdf", contentType = "application/pdf")
        h.channel.handleIncoming(dm("m1", "look at this").copy(attachments = listOf(photo, pdf)))
        h.channel.replayPending()
        assertEquals(2, h.received.size)
        assertEquals(2, h.notices.size)

        h.channel.acknowledge("m1")
        h.channel.replayPending()
        assertEquals(2, h.received.size)
        assertEquals(2, h.notices.size)
    }

    
    @Test fun quotedImagesDoNotExcuseAnUnsupportedFileButStillJoinATextReply() = runTest {
        val h = harness(save = everyImageSaved())
        val quotedPhoto = DiscordAttachment("q1", "old.png", 10L, "https://cdn.example/old.png", contentType = "image/png")
        val quote = DiscordReferencedMessage("q", "", attachments = listOf(quotedPhoto))
        val pdf = DiscordAttachment("f1", "report.pdf", 10L, "https://cdn.example/report.pdf", contentType = "application/pdf")

        h.channel.handleIncoming(dm("m1", "summarize this file").copy(attachments = listOf(pdf), referencedMessage = quote))
        assertTrue(h.received.isEmpty())
        assertEquals("Ezer can’t handle this kind of message yet. Please send text or images.", h.notices.single().text)

        h.channel.handleIncoming(dm("m2", "what is in it").copy(referencedMessage = quote))
        val task = h.received.single() as ChannelInput.Text
        assertEquals("what is in it\nAttachment: /workspace/inbox/discord_m2_0.png (10 B)", task.text)
        assertEquals(1, h.notices.size)
    }

    @Test fun unacknowledgedMessagesAreReplayedAfterReconnect() = runTest {
        val h = harness()
        h.channel.handleIncoming(dm("m1", "first"))
        h.channel.replayPending()
        assertEquals(listOf("m1", "m1"), h.received.map { (it as ChannelInput.Text).messageId })

        h.channel.acknowledge("m1")
        h.channel.replayPending()
        assertEquals(2, h.received.size)
    }

    @Test fun resultGoesOutAsNewMessageAndDeletesItsRunsPlaceholder() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            server.enqueue(MockResponse().setBody("""{"id":"m1","channel_id":"dm1"}"""))
            server.enqueue(MockResponse().setBody("""{"id":"m2","channel_id":"dm1"}"""))
            channel.send(peer, Delivery.Notice(RunDeliveryIds.accepted("run-1"), peer.threadId, "Ezer is thinking…"))
            channel.send(peer, Delivery.Notice(RunDeliveryIds.accepted("run-2"), peer.threadId, "Ezer is thinking…"))
            server.takeRequest(); server.takeRequest()

            server.enqueue(MockResponse().setBody("""{"id":"m3","channel_id":"dm1"}"""))
            server.enqueue(MockResponse().setResponseCode(204))
            assertEquals(SendOutcome.Delivered, channel.send(peer, Delivery.Result(RunDeliveryIds.result("run-1"), peer.threadId, "All done")))

            val result = server.takeRequest()
            assertEquals("POST", result.method)
            assertTrue(result.body.readUtf8().contains("All done"))
            val delete = server.takeRequest()
            assertEquals("DELETE", delete.method)
            assertEquals("/api/v10/channels/dm1/messages/m1", delete.path)
        } finally {
            server.shutdown()
        }
    }

    @Test fun reconnectCatchesUpOwnerMessagesAfterTheLastOneSeen() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput>()
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { received += it })
            channel.handleIncoming(dm("1000", "seen live"))
            channel.acknowledge("1000")
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
            channel.handleIncoming(guild("1004", owner, "<@bot1> another task"))
            channel.acknowledge("1004")
            received.clear()
            server.enqueue(MockResponse().setBody("""[
                {"id":"1003","channel_id":"dm1","author":{"id":"bot1","username":"ezer","bot":true},"content":"reply"},
                {"id":"1002","channel_id":"dm1","author":{"id":"owner1","username":"alice"},"content":"second"},
                {"id":"999","channel_id":"dm1","author":{"id":"owner1","username":"alice"},"content":"old"},
                {"id":"1001","channel_id":"dm1","author":{"id":"owner1","username":"alice"},"content":"first"}
            ]"""))

            channel.catchUp()

            assertTrue(server.takeRequest().path!!.startsWith("/api/v10/channels/dm1/messages?after=1000"))
            assertEquals(listOf("1001", "1002"), received.map { (it as ChannelInput.Text).messageId })
        } finally {
            server.shutdown()
        }
    }

    @Test fun reconnectCatchesUpABacklogLongerThanOnePage() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput>()
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { received += it })
            channel.handleIncoming(dm("1000", "seen live"))
            channel.acknowledge("1000")
            received.clear()
            server.enqueue(MockResponse().setBody(historyPage((1100 downTo 1001).toList())))
            server.enqueue(MockResponse().setBody(historyPage(listOf(1102, 1101))))

            channel.catchUp()

            assertEquals((1001..1102).map(Int::toString), received.map { (it as ChannelInput.Text).messageId })
            assertEquals("1102", store.catchUpCursor())
            val first = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))
            assertEquals("/api/v10/channels/dm1/messages?after=1000&limit=100", first.path)
            val second = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))
            assertEquals("/api/v10/channels/dm1/messages?after=1100&limit=100", second.path)
        } finally {
            server.shutdown()
        }
    }

    
    private fun historyPage(ids: List<Int>) = ids.joinToString(",", "[", "]") {
        """{"id":"$it","channel_id":"dm1","author":{"id":"owner1","username":"alice"},"content":"task $it"}"""
    }

    @Test fun freshBindingDoesNotReplayHistory() = runTest {
        val h = harness()
        h.channel.catchUp()
        assertTrue(h.received.isEmpty())
    }

    private val stranger = DiscordUser("stranger", "bob")

    private fun guild(id: String, author: DiscordUser, text: String, image: Boolean = false) =
        dm(id, text, image = image).copy(channelId = "chan1", guildId = "guild1", author = author)

    @Test fun guildMessagesAreIgnoredAndNotSavedWhileTogglesAreOff() = runTest {
        val h = harness()
        h.channel.handleIncoming(guild("g1", owner, "<@bot1> check battery"))
        assertTrue(h.received.isEmpty())
        assertFalse(h.store.hasMessage("g1"))

        h.store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        h.channel.handleIncoming(guild("g2", owner, "just chatting"))
        assertTrue(h.received.isEmpty())
        assertFalse(h.store.hasMessage("g2"))
    }

    
    @Test fun guildMentionsAreKeyedPerSenderSoStrangersCannotAnswerOrStopOwnersTask() = runTest {
        val ownerThread = groupPeer(DiscordChannel.ID, "owner1", "chan1").threadId
        val ask = Delivery.Ask("d1", ownerThread, "ask-1", Delivery.Ask.Kind.Input, "Which one?")
        val h = harness(asks = { thread -> ask.takeIf { thread == ownerThread } })
        h.store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))

        h.channel.handleIncoming(guild("g1", stranger, "<@bot1> the second one"))
        h.channel.handleIncoming(guild("g2", stranger, "<@!bot1> /stop"))
        h.channel.handleIncoming(guild("g3", owner, "<@bot1> the first one"))

        val (a, b, c) = h.received.map { it as ChannelInput.Text }
        assertEquals("the second one", a.text)
        assertNull(a.replyToAskId)
        assertEquals("/stop", b.text)
        assertTrue(a.peer.threadId == b.peer.threadId && a.peer.threadId != ownerThread)
        assertEquals(ownerThread, c.peer.threadId)
        assertEquals("ask-1", c.replyToAskId)
        assertTrue(h.received.all { it.peer.group == "chan1" })
    }

    @Test fun ownerOnlyModeIgnoresOthersAndImageOnlyMentionStillCounts() = runTest {
        val h = harness()
        h.store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        h.channel.handleIncoming(guild("g1", stranger, "<@bot1> hi"))
        h.channel.handleIncoming(guild("g2", owner, "<@bot1>"))
        assertTrue(h.received.isEmpty())

        h.channel.handleIncoming(guild("g3", owner, "<@bot1>", image = true))
        assertEquals(1, h.received.size)
        assertTrue((h.received[0] as ChannelInput.Text).text.contains("/workspace/inbox/discord_g3.png"))
    }

    @Test fun groupRepliesGoToTheGuildChannel() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))
            val peer = groupPeer(DiscordChannel.ID, "stranger", "chan1")
            server.enqueue(MockResponse().setBody("""{"id":"m1","channel_id":"chan1"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(peer, Delivery.Result(RunDeliveryIds.result("run-1"), peer.threadId, "Hello")))
            assertEquals("/api/v10/channels/chan1/messages", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    
    @Test fun anotherMentionDoesNotRetargetEarlierTextOrImage() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
            val sent = object : DiscordImages {
                override suspend fun saveIncoming(message: DiscordMessage, peer: ChannelPeer, maxBytes: Long): List<SavedChannelImage> = emptyList()
                override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = true
                override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = byteArrayOf(1, 2, 3)
            }
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, sent, { 1024L }, { "images failed" },
            )
            val received = mutableListOf<ChannelInput>()
            channel.start(ChannelInputSink { received += it })
            channel.handleIncoming(guild("g9", owner, "<@bot1> draw a cat"))
            val inGuild = received.single().peer
            channel.handleIncoming(guild("g10", owner, "<@bot1> another task"))
            assertEquals(inGuild.threadId, received.last().peer.threadId)
            server.enqueue(MockResponse().setBody("""{"id":"m1","channel_id":"chan1"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(inGuild, Delivery.Result("result:first", inGuild.threadId, "First result")))
            val reply = server.takeRequest().body.readUtf8()
            assertTrue(reply, reply.contains("\"message_id\":\"g9\""))
            val image = Delivery.Image(RunDeliveryIds.result("run-1"), inGuild.threadId, "/workspace/out/cat.png", "cat.png", 3)
            repeat(2) { server.enqueue(MockResponse().setBody("""{"id":"m2","channel_id":"chan1"}""")) }

            assertEquals(SendOutcome.Delivered, channel.send(inGuild, image))
            val quoted = server.takeRequest().body.readUtf8()
            assertTrue(quoted, quoted.contains("\"message_reference\":{\"message_id\":\"g9\",\"fail_if_not_exists\":false}"))
            assertEquals(SendOutcome.Delivered, channel.send(peer, image.copy(threadId = peer.threadId)))
            assertFalse(server.takeRequest().body.readUtf8().contains("message_reference"))
        } finally {
            server.shutdown()
        }
    }
}
