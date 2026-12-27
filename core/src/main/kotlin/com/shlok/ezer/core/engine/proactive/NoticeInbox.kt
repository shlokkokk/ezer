package com.shlok.ezer.core.engine.proactive

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NoticeLine(
    val title: String,
    val text: String,
    val atMs: Long,
)

class NoticeInbox(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val historyLimit: Int = HISTORY_LIMIT,
) {
    data class Snapshot(
        val records: List<NoticeRecord>,
        val day: Long,
        val received: Int,
        val kept: Int,
        val history: Map<String, List<NoticeLine>> = emptyMap(),
    )

    private val items = LinkedHashMap<String, NoticeRecord>()
    private val history = HashMap<String, MutableList<NoticeLine>>()
    private var day: Long = currentDay()
    private var received: Int = 0
    private var kept: Int = 0

    private val _state = MutableStateFlow(buildSnapshot())
    val state: StateFlow<Snapshot> = _state.asStateFlow()

    @Synchronized
    fun noteReceived() {
        rollover()
        received++
        publish()
    }

    @Synchronized
    fun add(record: NoticeRecord) {
        rollover()
        val prev = items.remove(record.key)
        if (record.messages.isNotEmpty()) {
            history.remove(record.key)
        } else if (prev != null && prev.messages.isEmpty() && prev.text != record.text && prev.text.isNotBlank()) {
            val h = history.getOrPut(record.key) { mutableListOf() }
            h.add(NoticeLine(prev.title, prev.text, prev.postedAtMs))
            while (h.size > historyLimit) {
                h.removeAt(0)
            }
        }
        items[record.key] = record
        while (items.size > capacity) {
            val oldest = items.entries.iterator().next().key
            items.remove(oldest)
            history.remove(oldest)
        }
        kept++
        publish()
    }

    @Synchronized
    fun remove(key: String) {
        items.remove(key)
        history.remove(key)
        publish()
    }

    @Synchronized
    fun retainKeys(active: Set<String>): Int {
        var removed = 0
        val it = items.entries.iterator()
        while (it.hasNext()) {
            val key = it.next().key
            if (key !in active) {
                it.remove()
                history.remove(key)
                removed++
            }
        }
        if (removed > 0) publish()
        return removed
    }

    @Synchronized
    fun removePackages(keep: (String) -> Boolean) {
        var changed = false
        val it = items.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (!keep(entry.value.packageName)) {
                it.remove()
                history.remove(entry.key)
                changed = true
            }
        }
        if (changed) publish()
    }

    @Synchronized
    fun clear() {
        items.clear()
        history.clear()
        day = currentDay()
        received = 0
        kept = 0
        publish()
    }

    @Synchronized
    fun snapshot(): Snapshot {
        if (rollover()) publish()
        return buildSnapshot()
    }

    private fun currentDay(): Long = Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate().toEpochDay()

    private fun rollover(): Boolean {
        val today = currentDay()
        if (today != day) {
            day = today
            received = 0
            kept = 0
            return true
        }
        return false
    }

    private fun buildSnapshot(): Snapshot = Snapshot(
        records = items.values.toList(),
        day = day,
        received = received,
        kept = kept,
        history = history.mapValues { it.value.toList() },
    )

    private fun publish() {
        _state.value = buildSnapshot()
    }

    companion object {
        const val DEFAULT_CAPACITY = 200
        const val HISTORY_LIMIT = 10
    }
}
