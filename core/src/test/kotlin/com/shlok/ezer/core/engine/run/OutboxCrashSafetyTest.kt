package com.shlok.ezer.core.engine.run

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class OutboxCrashSafetyTest {
    private val peer = ChannelPeer("tg", "owner-1", threadId = "t1")
    private val msg = Delivery.Result("result:r1", "t1", "Done")

    private class FakeChannel(
        override val id: String = "tg",
        override val confirms: Boolean = false,
        private val alive: Boolean = true,
        private val onSend: suspend (ChannelPeer, Delivery) -> SendOutcome,
    ) : Channel {
        val sendCount = AtomicInteger(0)
        override fun isAlive(peer: ChannelPeer): Boolean = alive
        override fun start(sink: ChannelInputSink): AutoCloseable = AutoCloseable {}
        override suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome {
            sendCount.incrementAndGet()
            return onSend(peer, delivery)
        }
    }

    @Test
    fun crashDuringAttemptingTransitionsToUncertainWithoutResending() = runBlocking {
        val store = MemoryOutboxStore()
        val outbox = Outbox(store)
        store.save(DeliveryRecord(peer, msg, DeliveryState.Attempting))

        val ch = FakeChannel { _, _ -> SendOutcome.Delivered }
        val result = outbox.deliver(ch, peer, msg)

        assertEquals(DeliveryState.Uncertain, result.state)
        assertEquals(0, ch.sendCount.get())
        assertEquals(1, outbox.uncertain().size)
    }

    @Test
    fun neverDoubleSendsForTerminalOrUncertainStates() = runBlocking {
        for (state in listOf(DeliveryState.Delivered, DeliveryState.Failed, DeliveryState.Uncertain)) {
            val store = MemoryOutboxStore()
            val outbox = Outbox(store)
            store.save(DeliveryRecord(peer, msg, state))
            val ch = FakeChannel { _, _ -> SendOutcome.Delivered }

            val result = outbox.deliver(ch, peer, msg)
            assertEquals("State $state should be preserved", state, result.state)
            assertEquals("State $state must not re-send", 0, ch.sendCount.get())
        }
    }

    @Test
    fun cancellationDuringSendRethrowsAndLeavesAttempting() = runBlocking {
        val store = MemoryOutboxStore()
        val outbox = Outbox(store)
        outbox.prepare(peer, listOf(msg))

        val ch = FakeChannel { _, _ -> throw CancellationException("killed") }
        var caught = false
        try {
            outbox.deliver(ch, peer, msg)
        } catch (_: CancellationException) {
            caught = true
        }
        assertTrue(caught)
        assertEquals(DeliveryState.Attempting, store.get(msg.id)?.state)

        // Recovery after crash must NOT re-send.
        val recoveryChannel = FakeChannel { _, _ -> SendOutcome.Delivered }
        val recovered = outbox.deliver(recoveryChannel, peer, msg)
        assertEquals(DeliveryState.Uncertain, recovered.state)
        assertEquals(0, recoveryChannel.sendCount.get())
    }

    @Test
    fun ioExceptionMapsToUncertainAndChannelRejectionToFailed() = runBlocking {
        val ioOutcome = sendOutcomeOf(IOException("timeout"))
        assertEquals(SendOutcome.Uncertain, ioOutcome)

        val rej = object : RuntimeException("blocked"), ChannelRejection {}
        assertEquals(SendOutcome.Failed, sendOutcomeOf(rej))
    }

    @Test
    fun deadChannelSavesFailedWithoutSending() = runBlocking {
        val outbox = Outbox()
        val ch = FakeChannel(alive = false) { _, _ -> SendOutcome.Delivered }
        val rec = outbox.deliver(ch, peer, msg)
        assertEquals(DeliveryState.Failed, rec.state)
        assertEquals(0, ch.sendCount.get())
    }

    @Test
    fun concurrentDeliverCallsSendOnlyOnce() = runBlocking {
        val outbox = Outbox()
        outbox.prepare(peer, listOf(msg))
        val ch = FakeChannel { _, _ ->
            delay(20)
            SendOutcome.Delivered
        }
        val results = coroutineScope {
            (1..5).map { async { outbox.deliver(ch, peer, msg) } }.awaitAll()
        }
        assertEquals(1, ch.sendCount.get())
        assertTrue(results.all { it.state == DeliveryState.Delivered })
    }

    @Test(expected = IllegalArgumentException::class)
    fun conflictingDeliveryThrows() = runBlocking {
        val outbox = Outbox()
        outbox.prepare(peer, listOf(msg))
        val other = Delivery.Result("result:r1", "t1", "Different text")
        outbox.prepare(peer, listOf(other))
    }
}
