package com.shlok.ezer.task

import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.ChannelInputSink
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.DeliveryState
import com.shlok.ezer.core.engine.run.Outbox
import com.shlok.ezer.core.run.SendOutcome
import com.shlok.ezer.strings.EnglishStrings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ResultDeliveryTest {
    @get:Rule val texts = EnglishStrings()
    private val peer = ChannelPeer("chatapp", "owner", "thread")
    private val result = Delivery.Result("result:run", "thread", "done")
    private fun file(name: String, id: Int) = SharedFile(name, 12L, "Download/Ezer/$name", "content://downloads/$id", "a".repeat(64))

    private class RecordingChannel(override val supportsImages: Boolean = true, val outcome: (Delivery) -> SendOutcome = { SendOutcome.Delivered }) : Channel {
        override val id = "chatapp"
        override val confirms = false
        val sent = mutableListOf<Delivery>()
        override fun start(sink: ChannelInputSink) = AutoCloseable {}
        override suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome { sent += delivery; return outcome(delivery) }
    }

    @Test fun recordsAllPartsBeforeSendingAndOnlyIncludesExportedImages() = runTest {
        val outbox = Outbox()
        val channel = RecordingChannel { assertEquals(3, outbox.records().size); SendOutcome.Delivered }
        val image = file("screen.png", 1)
        ResultDelivery.prepare(outbox, channel, peer, result, listOf(image, file("table.csv", 3), file("photo.JPG", 2), image))
        assertTrue(channel.sent.isEmpty())
        assertEquals(DeliveryState.Delivered, ResultDelivery.send(outbox, channel, peer, result))
        assertEquals(listOf("result:run", "result:run:image:0", "result:run:image:1"), channel.sent.map { it.id })
        assertEquals(image.uri, (channel.sent[1] as Delivery.Image).uri)
        assertEquals(image.sha256, (channel.sent[1] as Delivery.Image).sha256)
    }

    @Test fun scheduledFailureStreakIsSavedBeforeSending() = runTest {
        val outbox = Outbox()
        val channel = RecordingChannel()
        val failure = TaskState.Failed("no web page open", FailKind.Environment)
        val result = TaskService.resultDelivery("result:plan", peer.threadId, failure, failureStreak = 3)

        ResultDelivery.prepare(outbox, channel, peer, result, emptyList())
        val saved = outbox.records().single { it.state == DeliveryState.Pending }.delivery as Delivery.Result
        assertEquals("Scheduled task failed 3 times in a row", saved.title)
        assertEquals("no web page open\nYou can pause or change this plan on the Scheduled tasks page.", saved.text)
        assertEquals(DeliveryState.Delivered, ResultDelivery.send(outbox, channel, peer, result))
        assertEquals(listOf(saved), channel.sent)
    }

    @Test fun uncertainImageDoesNotResendSuccessfulTextOrImages() = runTest {
        val outbox = Outbox()
        val channel = RecordingChannel { if (it.id.endsWith(":image:1")) SendOutcome.Uncertain else SendOutcome.Delivered }
        ResultDelivery.prepare(outbox, channel, peer, result, listOf(file("one.png", 1), file("two.jpg", 2)))
        assertEquals(DeliveryState.Uncertain, ResultDelivery.send(outbox, channel, peer, result))
        assertEquals(DeliveryState.Delivered, outbox.get(result.id)?.state)
        assertEquals(DeliveryState.Uncertain, outbox.get("result:run:image:1")?.state)
        assertEquals("uncertain:result:run", channel.sent.last().id)
        val sent = channel.sent.toList()
        assertEquals(DeliveryState.Uncertain, ResultDelivery.send(outbox, channel, peer, result))
        assertEquals(sent, channel.sent)
    }

    @Test fun definiteImageFailureGetsOneRecordedNotice() = runTest {
        val outbox = Outbox()
        val channel = RecordingChannel { if (it is Delivery.Image) SendOutcome.Failed else SendOutcome.Delivered }
        ResultDelivery.prepare(outbox, channel, peer, result, listOf(file("one.png", 1)))
        assertEquals(DeliveryState.Failed, ResultDelivery.send(outbox, channel, peer, result))
        ResultDelivery.send(outbox, channel, peer, result)
        assertEquals(listOf(result.id, "result:run:image:0", "failed:result:run"), channel.sent.map { it.id })
    }

    @Test fun deliveredTextWithFailedImagesSaysTheTextArrived() = runTest {
        val outbox = Outbox()
        val channel = RecordingChannel { if (it is Delivery.Image) SendOutcome.Failed else SendOutcome.Delivered }
        ResultDelivery.prepare(outbox, channel, peer, result, listOf(file("one.png", 1), file("two.jpg", 2)))
        assertEquals(DeliveryState.Failed, ResultDelivery.send(outbox, channel, peer, result))

        val notice = channel.sent.last() as Delivery.Notice
        assertEquals("failed:result:run", notice.id)
        assertEquals("The last task’s text result was delivered, but 2 images couldn’t be sent. Check the chat.", notice.text)

        val sent = channel.sent.toList()
        ResultDelivery.send(outbox, channel, peer, result)
        assertEquals(sent, channel.sent)
    }

    @Test fun failedTextKeepsTheDeliveryFailureNotice() = runTest {
        val outbox = Outbox()
        val channel = RecordingChannel { if (it is Delivery.Result) SendOutcome.Failed else SendOutcome.Delivered }
        ResultDelivery.prepare(outbox, channel, peer, result, listOf(file("one.png", 1)))
        assertEquals(DeliveryState.Failed, ResultDelivery.send(outbox, channel, peer, result))

        val notice = channel.sent.last() as Delivery.Notice
        assertEquals("failed:result:run", notice.id)
        assertEquals("The last task finished, but its result notification failed. Check the chat.", notice.text)
    }

    @Test fun textOnlyChannelsDoNotReceiveImageDeliveries() = runTest {
        val outbox = Outbox()
        val channel = RecordingChannel(supportsImages = false)
        ResultDelivery.prepare(outbox, channel, peer, result, listOf(file("one.png", 1)))
        assertEquals(DeliveryState.Delivered, ResultDelivery.send(outbox, channel, peer, result))
        assertEquals(listOf(result), channel.sent)
    }
}
