package com.shlok.ezer.core.engine.run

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

val StoredRun.neverStartedScheduled: Boolean
    get() = phase == RunPhase.Queued && triggerWindowKey != null

fun MutableMap<RunId, StoredRun>.putTakingOver(run: StoredRun) {
    val existing = this[run.id]
    if (existing == null || run.epoch >= existing.epoch) {
        this[run.id] = run
    }
}

interface RunStore {
    fun save(run: StoredRun)
    fun get(id: RunId): StoredRun?
    fun all(): List<StoredRun>

    fun interruptUnfinished(live: Set<RunId> = emptySet()): List<StoredRun> {
        val interrupted = ArrayList<StoredRun>()
        for (run in all()) {
            if (run.phase != RunPhase.Ended &&
                run.phase != RunPhase.Interrupted &&
                run.id !in live &&
                !run.neverStartedScheduled
            ) {
                val updated = run.copy(phase = RunPhase.Interrupted)
                save(updated)
                interrupted.add(updated)
            }
        }
        return interrupted
    }
}

class MemoryRunStore : RunStore {
    private val runs = LinkedHashMap<RunId, StoredRun>()

    @Synchronized
    override fun save(run: StoredRun) {
        runs[run.id] = run
    }

    @Synchronized
    override fun get(id: RunId): StoredRun? = runs[id]

    @Synchronized
    override fun all(): List<StoredRun> = runs.values.toList()

    @Synchronized
    override fun interruptUnfinished(live: Set<RunId>): List<StoredRun> =
        super.interruptUnfinished(live)
}
