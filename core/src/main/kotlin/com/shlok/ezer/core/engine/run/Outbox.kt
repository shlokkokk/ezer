package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.DeliveryRecord
import com.shlok.ezer.core.run.DeliveryState
import com.shlok.ezer.core.run.MemoryOutboxStore
import com.shlok.ezer.core.run.OutboxStore
import com.shlok.ezer.core.run.SendOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Sends each message at most once. What is written down before the send tells after a crash whether it may have gone out, and then it is
 * never sent again. Messages to one person keep their order; a slow service does not hold up the others.
 */
class Outbox(private val store: OutboxStore = MemoryOutboxStore()) {
    private val books = Mutex()
    private val lines = ConcurrentHashMap<String, Mutex>()

    /** Writes every part down before the first one is sent, so that a restart also knows about pictures that did not go out. */
    suspend fun prepare(peer: ChannelPeer, deliveries: List<Delivery>) = books.withLock {
        require(deliveries.distinctBy { it.id }.size == deliveries.size)
        val new = deliveries.filter { require(it.threadId == peer.threadId); known(peer, it) == null }
        store.saveAll(new.map { DeliveryRecord(peer, it, DeliveryState.Pending) })
    }

    suspend fun deliver(channel: Channel, peer: ChannelPeer, delivery: Delivery): DeliveryRecord {
        require(peer.channelId == channel.id)
        return lines.computeIfAbsent("${peer.channelId}\n${peer.peerId}") { Mutex() }.withLock {
            val begun = books.withLock { begin(channel, peer, delivery) }
            if (begun.state != DeliveryState.Attempting) return begun
            val end = try {
                channel.send(peer, delivery).state
            } catch (e: CancellationException) {
                throw e // It stays marked as begun. Nobody knows how far it got.
            } catch (_: Throwable) {
                DeliveryState.Uncertain
            }
            books.withLock { begun.to(end) }
        }
    }

    /** The record as it is before the send. Only one that is [DeliveryState.Attempting] is to be sent now. */
    private fun begin(channel: Channel, peer: ChannelPeer, delivery: Delivery): DeliveryRecord {
        val before = known(peer, delivery) ?: DeliveryRecord(peer, delivery, DeliveryState.Pending).also(store::save)
        return when {
            before.state == DeliveryState.Attempting -> before.to(DeliveryState.Uncertain)
            before.state != DeliveryState.Pending -> before
            channel.isAlive(peer) -> before.to(DeliveryState.Attempting)
            else -> before.to(DeliveryState.Failed)
        }
    }

    private fun known(peer: ChannelPeer, delivery: Delivery): DeliveryRecord? = store.get(delivery.id)
        ?.also { require(it.peer == peer && it.delivery == delivery) { "delivery id used for different content" } }

    private fun DeliveryRecord.to(next: DeliveryState) = copy(state = next).also(store::save)

    private val SendOutcome.state get() = when (this) {
        SendOutcome.Delivered -> DeliveryState.Delivered
        SendOutcome.Failed -> DeliveryState.Failed
        SendOutcome.Uncertain -> DeliveryState.Uncertain
    }

    fun uncertain(): List<DeliveryRecord> = store.all().filter { it.state == DeliveryState.Attempting || it.state == DeliveryState.Uncertain }
    fun get(id: String): DeliveryRecord? = store.get(id)
    fun records(): List<DeliveryRecord> = store.all()
}
