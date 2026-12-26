package com.shlok.ezer.core.engine.run

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class DeliveryState {
    Pending,
    Attempting,
    Delivered,
    Failed,
    Uncertain,
}

data class DeliveryRecord(
    val peer: ChannelPeer,
    val delivery: Delivery,
    val state: DeliveryState,
)

interface OutboxStore {
    fun get(id: String): DeliveryRecord?
    fun save(record: DeliveryRecord)
    fun saveAll(records: List<DeliveryRecord>)
    fun all(): List<DeliveryRecord>
}

class MemoryOutboxStore : OutboxStore {
    private val records = LinkedHashMap<String, DeliveryRecord>()

    @Synchronized
    override fun get(id: String): DeliveryRecord? = records[id]

    @Synchronized
    override fun save(record: DeliveryRecord) {
        records[record.delivery.id] = record
    }

    @Synchronized
    override fun saveAll(records: List<DeliveryRecord>) {
        for (record in records) {
            this.records[record.delivery.id] = record
        }
    }

    @Synchronized
    override fun all(): List<DeliveryRecord> = records.values.toList()
}

class Outbox(
    private val store: OutboxStore = MemoryOutboxStore(),
) {
    private val lock = Mutex()

    suspend fun prepare(peer: ChannelPeer, deliveries: List<Delivery>) {
        lock.withLock {
            val pending = deliveries.mapNotNull { delivery ->
                val existing = store.get(delivery.id)
                if (existing == null) {
                    DeliveryRecord(peer, delivery, DeliveryState.Pending)
                } else {
                    require(existing.peer == peer && existing.delivery == delivery) {
                        "Outbox delivery conflict for id ${delivery.id}"
                    }
                    null
                }
            }
            if (pending.isNotEmpty()) {
                store.saveAll(pending)
            }
        }
    }

    suspend fun deliver(channel: Channel, peer: ChannelPeer, delivery: Delivery): DeliveryRecord = lock.withLock {
        val existing = store.get(delivery.id)
        if (existing != null) {
            require(existing.peer == peer && existing.delivery == delivery) {
                "Outbox delivery conflict for id ${delivery.id}"
            }
            when (existing.state) {
                DeliveryState.Attempting -> {
                    val uncertain = existing.copy(state = DeliveryState.Uncertain)
                    store.save(uncertain)
                    return@withLock uncertain
                }
                DeliveryState.Failed,
                DeliveryState.Uncertain,
                DeliveryState.Delivered -> return@withLock existing
                DeliveryState.Pending -> Unit
            }
        }

        if (!channel.isAlive(peer)) {
            val failed = DeliveryRecord(peer, delivery, DeliveryState.Failed)
            store.save(failed)
            return@withLock failed
        }

        val attempting = DeliveryRecord(peer, delivery, DeliveryState.Attempting)
        store.save(attempting)

        val finalState = try {
            when (channel.send(peer, delivery)) {
                SendOutcome.Delivered -> DeliveryState.Delivered
                SendOutcome.Failed -> DeliveryState.Failed
                SendOutcome.Uncertain -> DeliveryState.Uncertain
            }
        } catch (e: CancellationException) {
            // Leave record in Attempting so recovery marks it Uncertain instead of double-sending.
            throw e
        } catch (_: Exception) {
            DeliveryState.Uncertain
        }

        val result = DeliveryRecord(peer, delivery, finalState)
        store.save(result)
        result
    }

    fun uncertain(): List<DeliveryRecord> = store.all().filter { it.state == DeliveryState.Uncertain }

    fun get(id: String): DeliveryRecord? = store.get(id)

    fun records(): List<DeliveryRecord> = store.all()
}
