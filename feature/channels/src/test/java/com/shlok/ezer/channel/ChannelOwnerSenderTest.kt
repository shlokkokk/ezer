package com.shlok.ezer.channel

import com.shlok.ezer.core.engine.channels.ChannelOwnerResult
import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.ChannelInputSink
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.engine.run.Outbox
import com.shlok.ezer.core.run.SendOutcome
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelOwnerSenderTest {
    private class CountingChannel(override val id: String, var outcome: SendOutcome = SendOutcome.Delivered) : Channel {
        override val confirms = false
        val sent = mutableListOf<ChannelPeer>()
        override fun start(sink: ChannelInputSink) = AutoCloseable {}
        override suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome {
            sent += peer
            return outcome
        }
    }

    private val channels = listOf("matrix", "telegram", "discord", "slack").associateWith { CountingChannel(it) }
    private fun peer(id: String) = ChannelPeer(id, "owner", "$id-thread")

    @Test fun defaultsToMostRecentlyActiveBoundChannelAndHonoursNamedOne() = runTest {
        val runtimes = channels.keys.map { id -> RemoteChannel(id) { FakeRuntime(channels.getValue(id), peer(id)) } }
        val registry = RemoteChannels(runtimes)
        val targets = registry.ownerTargets(mapOf("slack" to 20L, "telegram" to 10L))
        assertEquals(listOf("slack", "telegram", "matrix", "discord"), targets.map { it.channelId })

        val port = AndroidChannelOwnerPort({ targets }, registry::channelFor, Outbox(), "run-1")
        assertEquals(ChannelOwnerResult.Status.Delivered, port.send("result").status)
        assertEquals(1, channels.getValue("slack").sent.size)
        assertEquals(ChannelOwnerResult.Status.Delivered, port.send("result", "discord").status)
        assertEquals(listOf(peer("discord")), channels.getValue("discord").sent)
    }

    @Test fun unboundOrRebindedChannelIsUnavailableWithoutSending() = runTest {
        var targets = listOf(peer("telegram"))
        val port = AndroidChannelOwnerPort({ targets }, { channels[it] }, Outbox(), "run-1")
        assertEquals(ChannelOwnerResult.Status.Unavailable, port.send("result", "matrix").status)
        targets = listOf(ChannelPeer("telegram", "someone-else", "t2"))
        assertEquals(ChannelOwnerResult.Status.Unavailable, port.send("result").status)
        assertEquals(0, channels.values.sumOf { it.sent.size })
    }

    @Test fun sameTextDeliversOnceAndUncertainIsNotResent() = runTest {
        val channel = channels.getValue("matrix").apply { outcome = SendOutcome.Uncertain }
        val port = AndroidChannelOwnerPort({ listOf(peer("matrix")) }, { channels[it] }, Outbox(), "run-1")
        assertEquals(ChannelOwnerResult.Status.Uncertain, port.send("result").status)
        assertEquals(ChannelOwnerResult.Status.Uncertain, port.send("result").status)
        assertEquals(1, channel.sent.size)
    }

    private class FakeRuntime(override val channel: Channel, private val peer: ChannelPeer) : ChannelRuntime {
        override val title = ""
        override val service = android.app.Service::class.java
        override fun ensureRunning() {}
        override fun sync() = true
        override fun setEnabled(enabled: Boolean) {}
        override fun stop() {}
        override fun ownerDeliveryPeer() = peer
    }
}
