package com.shlok.ezer.core.run

data class StoredRun(
    val id: RunId,
    val threadId: String,
    val goal: String,
    val phase: RunPhase,
    val reply: String? = null,
    val deliveryId: String? = null,
    val roundInProgress: Boolean = false,
    val triggerWindowKey: String? = null,
    val runSucceeded: Boolean? = null,
    
    val channelPeer: ChannelPeer? = null,
    val channelMessageId: String? = null,
    
    val userText: String? = null,
    
    val followUpId: String? = null,
    
    val recordId: String? = null,
    
    val epoch: Long = 0,
)

interface RunStore {
    
    fun save(record: StoredRun)
    fun get(id: RunId): StoredRun?
    fun all(): List<StoredRun>

    
    fun interruptUnfinished(live: Set<RunId> = emptySet()): List<StoredRun> {
        val interrupted = all().filter {
            it.phase != RunPhase.Ended && it.phase != RunPhase.Interrupted && it.id !in live && !it.neverStartedScheduled
        }
        interrupted.forEach { save(it.copy(phase = RunPhase.Interrupted)) }
        return interrupted
    }
}

val StoredRun.neverStartedScheduled: Boolean
    get() = phase == RunPhase.Queued && triggerWindowKey != null

fun MutableMap<RunId, StoredRun>.putTakingOver(record: StoredRun) {
    val key = record.triggerWindowKey
    if (key != null && record.id !in this) values.removeAll { it.triggerWindowKey == key && it.neverStartedScheduled }
    this[record.id] = record
}

class MemoryRunStore : RunStore {
    private val records = linkedMapOf<RunId, StoredRun>()
    @Synchronized override fun save(record: StoredRun) { records.putTakingOver(record) }
    @Synchronized override fun get(id: RunId): StoredRun? = records[id]
    @Synchronized override fun all(): List<StoredRun> = records.values.toList()
}
