package com.shlok.ezer.core.engine.proactive

import kotlin.math.abs
import kotlinx.serialization.Serializable

@Serializable
data class NoticeEntry(
    val packageName: String,
    val atMs: Long,
    val title: String,
    val sender: String? = null,
    val text: String,
    val keyId: String = "",
    val sig: Int = 0,
    val styled: Boolean = false,
    val noted: Boolean = false,
    val group: Boolean? = null,
)

@Serializable
data class NoticeJournalData(
    val version: Int = 1,
    val sinceMs: Long,
    val entries: List<NoticeEntry> = emptyList(),
    val cutMs: Long = 0L,
)

class NoticeJournal(
    data: NoticeJournalData? = null,
    private val capacity: Int = CAPACITY,
    private val keepMs: Long = KEEP_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val entries = ArrayList<NoticeEntry>()
    var sinceMs: Long = data?.sinceMs ?: clock()
        private set
    private var cutMs: Long = data?.cutMs ?: 0L
    val expiredOnLoad: Boolean

    val completeSinceMs: Long get() = maxOf(sinceMs, cutMs)
    val size: Int get() = entries.size
    val pendingCount: Int get() = entries.count { !it.noted }

    init {
        if (data != null) {
            entries.addAll(data.entries)
        }
        expiredOnLoad = expire()
    }

    fun data(): NoticeJournalData = NoticeJournalData(
        version = 1,
        sinceMs = sinceMs,
        entries = entries.toList(),
        cutMs = cutMs,
    )

    fun add(record: NoticeRecord): Int {
        val keyId = NoticeDedup.idOf(record.key)
        var added = 0
        if (record.messages.isNotEmpty()) {
            for (m in record.messages) {
                if (m.text.isBlank()) continue
                val at = if (NoticeDedup.trusted(m.atMs, record.postedAtMs)) m.atMs else record.postedAtMs
                val sig = "${m.sender.orEmpty()}\u0000${m.text}\u0000$at".hashCode()
                val dup = entries.any { e ->
                    e.styled && e.keyId == keyId && e.sig == sig && e.sender == m.sender?.ifEmpty { null } && e.text == m.text
                }
                if (!dup) {
                    entries.add(
                        NoticeEntry(
                            packageName = record.packageName,
                            atMs = at,
                            title = record.title,
                            sender = m.sender?.ifEmpty { null },
                            text = m.text,
                            keyId = keyId,
                            sig = sig,
                            styled = true,
                            noted = false,
                            group = record.group,
                        ),
                    )
                    added++
                }
            }
        } else if (record.text.isNotBlank() || record.title.isNotBlank()) {
            val sig = "${record.title}\u0000${record.sender.orEmpty()}\u0000${record.text}".hashCode()
            val last = entries.lastOrNull { e ->
                !e.styled && e.keyId == keyId && e.sig == sig && e.text == record.text
            }
            if (last == null || abs(record.postedAtMs - last.atMs) >= LearnTuning.REPEAT_WINDOW_MS) {
                entries.add(
                    NoticeEntry(
                        packageName = record.packageName,
                        atMs = record.postedAtMs,
                        title = record.title,
                        sender = record.sender,
                        text = record.text,
                        keyId = keyId,
                        sig = sig,
                        styled = false,
                        noted = false,
                        group = record.group,
                    ),
                )
                added++
            }
        }
        trim()
        return added
    }

    fun between(fromMs: Long, toMs: Long): List<NoticeEntry> =
        entries.filter { it.atMs in fromMs until toMs }.sortedBy { it.atMs }

    fun around(packageName: String, title: String, fromMs: Long, toMs: Long): List<NoticeEntry> =
        entries.filter {
            it.packageName == packageName && (title.isEmpty() || it.title == title) && it.atMs in fromMs..toMs
        }.sortedBy { it.atMs }

    fun due(
        nowMs: Long,
        eligible: (String) -> Boolean,
        dueCount: Int,
        dueAgeMs: Long,
    ): String? {
        val byApp = entries.filter { !it.noted && eligible(it.packageName) }.groupBy { it.packageName }
        var bestPkg: String? = null
        var bestAge = Long.MAX_VALUE
        for ((pkg, list) in byApp) {
            val oldest = list.minOf { it.atMs }
            if (list.size >= dueCount || nowMs - oldest >= dueAgeMs) {
                if (oldest < bestAge) {
                    bestAge = oldest
                    bestPkg = pkg
                }
            }
        }
        return bestPkg
    }

    fun hasPending(fromMs: Long, toMs: Long, eligible: (String) -> Boolean): Boolean =
        entries.any { !it.noted && it.atMs in fromMs until toMs && eligible(it.packageName) }

    fun pending(packageName: String, limit: Int): List<NoticeEntry> =
        entries.filter { !it.noted && it.packageName == packageName }.sortedBy { it.atMs }.take(limit)

    fun markNoted(done: List<NoticeEntry>): Boolean {
        if (done.isEmpty()) return false
        val targets = done.toHashSet()
        var changed = false
        for (i in entries.indices) {
            val e = entries[i]
            if (!e.noted && e in targets) {
                entries[i] = e.copy(noted = true)
                changed = true
            }
        }
        return changed
    }

    fun expire(): Boolean = removeBefore(clock() - keepMs)

    fun removeBefore(beforeMs: Long): Boolean {
        var changed = false
        val it = entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.atMs < beforeMs) {
                if (e.atMs > cutMs) cutMs = e.atMs
                it.remove()
                changed = true
            }
        }
        return changed
    }

    fun removePackages(keep: (String) -> Boolean): Boolean = entries.removeAll { !keep(it.packageName) }

    fun removeKey(keyId: String, sinceMs: Long = Long.MIN_VALUE, untilMs: Long = Long.MAX_VALUE): Boolean =
        entries.removeAll { it.keyId == keyId && it.atMs in sinceMs..untilMs }

    fun packages(): Set<String> = entries.mapTo(LinkedHashSet()) { it.packageName }

    fun clear() {
        entries.clear()
        sinceMs = clock()
        cutMs = 0L
    }

    private fun trim() {
        if (entries.size <= capacity) return
        entries.sortBy { it.atMs }
        val excess = entries.size - capacity
        for (i in 0 until excess) {
            val e = entries[i]
            if (e.atMs > cutMs) cutMs = e.atMs
        }
        entries.subList(0, excess).clear()
    }

    companion object {
        const val CAPACITY = 2_000
        const val KEEP_MS = 48L * 3_600_000L
    }
}
