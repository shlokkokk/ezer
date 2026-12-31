package com.shlok.ezer.core.engine.proactive

import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What a notification said at one time. */
data class NoticeLine(val title: String, val text: String, val atMs: Long)

/** The notifications that are on the screen now, the latest last. Only in memory. */
class NoticeInbox(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val historyLimit: Int = HISTORY_LIMIT,
) {
    /** [received] and [kept] count since midnight. [history]: what a notification without messages of its own has said so far. */
    data class Snapshot(
        val records: List<NoticeRecord>, val day: Long, val received: Int, val kept: Int, val history: Map<String, List<NoticeLine>> = emptyMap(),
    )

    private val records = LinkedHashMap<String, NoticeRecord>()
    private val history = HashMap<String, List<NoticeLine>>()
    private var day = today()
    private var received = 0
    private var kept = 0
    private val current = MutableStateFlow(now())
    val state: StateFlow<Snapshot> = current.asStateFlow()

    private fun today(): Long = TopicPool.dayOf(clock(), zone())

    private fun now() = Snapshot(records.values.toList(), day, received, kept, history.toMap())

    private fun newDay() {
        val today = today()
        if (today == day) return
        day = today
        received = 0
        kept = 0
    }

    private fun publish() {
        history.keys.retainAll(records.keys)
        current.value = now()
    }

    @Synchronized fun noteReceived() {
        newDay()
        received++
        publish()
    }

    @Synchronized fun add(record: NoticeRecord) {
        newDay()
        kept++
        records -= record.key
        records[record.key] = record
        records.keys.minus(records.keys.toList().takeLast(capacity).toSet()).forEach(records::remove)
        if (record.messages.isEmpty()) remember(record) else history -= record.key
        publish()
    }

    /** Chats bring their earlier lines along. For all others the change of the text is the story. */
    private fun remember(record: NoticeRecord) {
        val before = history[record.key].orEmpty()
        val last = before.lastOrNull()
        if (last?.title == record.title && last.text == record.said) return
        history[record.key] = (before + NoticeLine(record.title, record.said, record.postedAtMs)).takeLast(historyLimit)
    }

    @Synchronized fun remove(key: String) {
        if (records.remove(key) != null) publish()
    }

    /** Drops what is no longer on the screen. Returns how many that were. */
    @Synchronized fun retainKeys(active: Set<String>): Int {
        val before = records.size
        if (records.keys.retainAll(active)) publish()
        return before - records.size
    }

    @Synchronized fun removePackages(keep: (String) -> Boolean) {
        if (records.values.removeAll { !keep(it.packageName) }) publish()
    }

    /** The counts of the day stay. */
    @Synchronized fun clear() {
        records.clear()
        publish()
    }

    @Synchronized fun snapshot(): Snapshot {
        newDay()
        publish()
        return current.value
    }

    companion object {
        const val DEFAULT_CAPACITY = 200
        const val HISTORY_LIMIT = 10
    }
}
