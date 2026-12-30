package com.shlok.ezer.core.engine.proactive

import kotlin.math.abs
import kotlinx.serialization.Serializable

/** One line of the journal: a notification, or one message of a chat ([styled]). [noted]: a note was made of it. */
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
data class NoticeJournalData(val version: Int = 1, val sinceMs: Long, val entries: List<NoticeEntry> = emptyList(), val cutMs: Long = 0L)

/** Everything that was said in the last two days, word for word. Not safe for several threads; the caller keeps it on one. */
class NoticeJournal(
    data: NoticeJournalData? = null,
    private val capacity: Int = CAPACITY,
    private val keepMs: Long = KEEP_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val entries = ArrayDeque(data?.entries.orEmpty())
    var sinceMs: Long = data?.sinceMs ?: clock()
        private set

    /** Up to here lines were pushed out because there were too many. */
    private var cutMs = data?.cutMs ?: 0L

    /** From here on nothing is missing. */
    val completeSinceMs: Long get() = maxOf(sinceMs, cutMs)

    val expiredOnLoad: Boolean = expire()
    val size: Int get() = entries.size
    val pendingCount: Int get() = entries.count { !it.noted }

    fun data(): NoticeJournalData = NoticeJournalData(sinceMs = sinceMs, entries = entries.toList(), cutMs = cutMs)

    /** Writes down what is new in a notification. Returns how many lines that were. */
    fun add(record: NoticeRecord): Int {
        val keyId = NoticeDedup.idOf(record.key)
        val new = if (record.messages.isEmpty()) listOfNotNull(line(record, keyId)) else messages(record, keyId)
        if (new.isEmpty()) return 0
        entries += new
        expire()
        while (entries.size > capacity) cutMs = maxOf(cutMs, entries.removeFirst().atMs)
        return new.size
    }

    private fun line(record: NoticeRecord, keyId: String): NoticeEntry? {
        if (record.title.isBlank() && record.text.isBlank()) return null
        val entry = NoticeEntry(
            record.packageName, record.postedAtMs, record.title, record.sender, record.text, keyId = keyId,
            sig = listOf(record.title, record.sender, record.text).hashCode(), group = record.group,
        )
        val last = entries.lastOrNull { !it.styled && it.keyId == keyId }
        val again = last != null && last.title == entry.title && last.sender == entry.sender && last.text == entry.text
        return entry.takeUnless { again && abs(entry.atMs - last!!.atMs) < LearnTuning.REPEAT_WINDOW_MS }
    }

    /** A chat brings its earlier messages along each time. */
    private fun messages(record: NoticeRecord, keyId: String): List<NoticeEntry> {
        val known = entries.filter { it.styled && it.keyId == keyId }.mapTo(HashSet()) { Triple(it.sig, it.sender, it.text) }
        return record.messages.mapNotNull { m ->
            val sig = listOf(m.sender, m.text, m.atMs).hashCode()
            if (m.text.isBlank() || !known.add(Triple(sig, m.sender, m.text))) return@mapNotNull null
            val at = if (NoticeDedup.trusted(m.atMs, record.postedAtMs)) minOf(m.atMs, record.postedAtMs) else record.postedAtMs
            NoticeEntry(record.packageName, at, record.title, m.sender, m.text, keyId = keyId, sig = sig, styled = true, group = record.group)
        }
    }

    // Reading

    fun between(fromMs: Long, toMs: Long): List<NoticeEntry> = select { it.atMs in fromMs until toMs }

    /** What a note was made of. [title] is the name as the note shows it; null: any chat of the app. */
    fun around(packageName: String, title: String?, fromMs: Long, toMs: Long): List<NoticeEntry> {
        // Notes saved by an earlier version can still have a count in the name.
        val name = title?.let { ContactIdentity.displayName(it) ?: it }
        return select { it.packageName == packageName && it.atMs in fromMs..toMs && (name == null || ContactIdentity.displayName(it.title) == name) }
    }

    private inline fun select(which: (NoticeEntry) -> Boolean): List<NoticeEntry> = entries.filter(which).sortedBy(NoticeEntry::atMs)

    /** The app whose lines should become notes now: enough of them, or old enough. The one that waits the longest goes first. */
    fun due(nowMs: Long, eligible: (String) -> Boolean, dueCount: Int, dueAgeMs: Long): String? =
        entries.filter { !it.noted && eligible(it.packageName) }.groupBy(NoticeEntry::packageName)
            .mapValues { (_, waiting) -> waiting.size to waiting.minOf(NoticeEntry::atMs) }
            .filterValues { (count, since) -> count >= dueCount || nowMs - since >= dueAgeMs }
            .minByOrNull { (_, waiting) -> waiting.second }?.key

    fun hasPending(fromMs: Long, toMs: Long, eligible: (String) -> Boolean): Boolean =
        entries.any { !it.noted && it.atMs in fromMs until toMs && eligible(it.packageName) }

    fun pending(packageName: String, limit: Int): List<NoticeEntry> = select { !it.noted && it.packageName == packageName }.take(limit)

    fun packages(): Set<String> = entries.mapTo(LinkedHashSet(), NoticeEntry::packageName)

    // Changing

    private data class Which(val packageName: String, val keyId: String, val sig: Int, val atMs: Long, val styled: Boolean) {
        constructor(e: NoticeEntry) : this(e.packageName, e.keyId, e.sig, e.atMs, e.styled)
    }

    fun markNoted(done: List<NoticeEntry>): Boolean {
        val which = done.mapTo(HashSet(), ::Which)
        var changed = false
        for ((i, e) in entries.withIndex()) {
            if (e.noted || Which(e) !in which) continue
            entries[i] = e.copy(noted = true)
            changed = true
        }
        return changed
    }

    fun expire(): Boolean = removeBefore(clock() - keepMs)

    fun removeBefore(beforeMs: Long): Boolean = entries.removeAll { it.atMs < beforeMs }

    fun removePackages(keep: (String) -> Boolean): Boolean = entries.removeAll { !keep(it.packageName) }

    /** The app took a notification back. What is already in a note stays, so that the note still has its source. */
    fun removeKey(keyId: String, sinceMs: Long, untilMs: Long = Long.MAX_VALUE): Boolean =
        entries.removeAll { it.keyId == keyId && !it.noted && it.atMs in sinceMs..untilMs }

    fun clear() {
        entries.clear()
        sinceMs = clock()
        cutMs = 0L
    }

    companion object {
        const val CAPACITY = 2_000
        const val KEEP_MS = 48 * 3_600_000L
    }
}
