package com.shlok.ezer.core.engine.proactive

import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class LearnOutcome {
    None,
    Opened,
    Dismissed,
}

data class LearnEvent(
    val seq: Long,
    val key: String,
    val packageName: String,
    val postedAtMs: Long,
    val title: String,
    val text: String,
    val outcome: LearnOutcome = LearnOutcome.None,
    val state: State = State.Pending,
    val topics: Set<String> = emptySet(),
    val sig: Long = 0L,
    val group: Boolean? = null,
    val seenAtMs: Long = postedAtMs,
    val titleIsSpeaker: Boolean = false,
) {
    enum class State { Pending, Sending, Done }
}

class LearnBuffer(private val capacity: Int = LearnTuning.BUFFER_CAP) {
    data class Summary(
        val total: Int = 0,
        val pending: Int = 0,
    )

    private val events = ArrayList<LearnEvent>()
    private val withdrawn = HashSet<String>()
    private var nextSeq = 1L

    private val _state = MutableStateFlow(Summary())
    val state: StateFlow<Summary> = _state.asStateFlow()

    val pendingCount: Int get() = events.count { it.state == LearnEvent.State.Pending }

    fun capture(record: NoticeRecord, newMessages: List<NoticeMessage> = emptyList()): Boolean {
        val textRaw = if (newMessages.isNotEmpty()) {
            newMessages.takeLast(LearnTuning.NEW_LINES_MAX).joinToString(LINE_BREAK) { m ->
                if (!m.sender.isNullOrBlank()) "${m.sender}: ${m.text}" else m.text
            }
        } else {
            record.said
        }
        val title = NoticeFilter.clean(record.title, LearnTuning.TITLE_MAX)
        val text = NoticeFilter.clean(textRaw, LearnTuning.TEXT_MAX)
        if (title.isBlank() && text.isBlank()) return false
        if (LearnText.sensitive(title) ||
            LearnText.sensitive(text) ||
            LearnText.sensitive("$title $text") ||
            (record.sender != null && LearnText.sensitive(record.sender)) ||
            (record.conversationTitle != null && LearnText.sensitive(record.conversationTitle)) ||
            record.messages.any { (!it.sender.isNullOrEmpty() && LearnText.sensitive(it.sender)) || LearnText.sensitive(it.text) }
        ) return false

        val sig = fingerprint("${record.packageName}\u0000$title\u0000$text")
        val dup = events.any { e ->
            e.key == record.key && e.sig == sig && abs(record.postedAtMs - e.seenAtMs) < LearnTuning.REPEAT_WINDOW_MS
        }
        if (dup) return false

        withdrawn.remove(record.key)
        events.add(
            LearnEvent(
                seq = nextSeq++,
                key = record.key,
                packageName = record.packageName,
                postedAtMs = record.postedAtMs,
                title = title,
                text = text,
                outcome = LearnOutcome.None,
                state = LearnEvent.State.Pending,
                topics = emptySet(),
                sig = sig,
                group = record.group,
                seenAtMs = record.postedAtMs,
                titleIsSpeaker = record.titleIsSpeaker,
            ),
        )
        while (events.size > capacity) {
            events.removeAt(0)
        }
        publish()
        return true
    }

    fun outcome(key: String, outcome: LearnOutcome): Set<String> {
        if (outcome == LearnOutcome.None || key in withdrawn) return emptySet()
        val attributed = LinkedHashSet<String>()
        var changed = false
        for (i in events.indices) {
            val e = events[i]
            if (e.key == key && e.outcome == LearnOutcome.None) {
                events[i] = e.copy(outcome = outcome)
                attributed.addAll(e.topics)
                changed = true
            }
        }
        if (changed) publish()
        return attributed
    }

    fun due(nowMs: Long, eligible: (String) -> Boolean): String? {
        if (events.any { it.state == LearnEvent.State.Sending }) return null
        val byApp = events.filter { it.state == LearnEvent.State.Pending && eligible(it.packageName) }
            .groupBy { it.packageName }
        var bestPkg: String? = null
        var bestOldest = Long.MAX_VALUE
        for ((pkg, list) in byApp) {
            val oldest = list.minOf { it.seenAtMs }
            if (list.size >= LearnTuning.DUE_COUNT || nowMs - oldest >= LearnTuning.DUE_AGE_MS) {
                if (oldest < bestOldest) {
                    bestOldest = oldest
                    bestPkg = pkg
                }
            }
        }
        return bestPkg
    }

    fun forgetKey(key: String, sinceMs: Long): Boolean {
        withdrawn.add(key)
        val removed = events.removeAll { it.key == key && it.seenAtMs >= sinceMs }
        if (removed) publish()
        return removed
    }

    fun begin(packageName: String): List<LearnEvent> {
        if (events.any { it.state == LearnEvent.State.Sending }) return emptyList()
        val selected = events.filter { it.state == LearnEvent.State.Pending && it.packageName == packageName }
            .sortedBy { it.seq }
            .take(LearnTuning.BATCH_MAX)
        if (selected.isEmpty()) return emptyList()
        val seqs = selected.mapTo(HashSet()) { it.seq }
        for (i in events.indices) {
            if (events[i].seq in seqs) {
                events[i] = events[i].copy(state = LearnEvent.State.Sending)
            }
        }
        publish()
        return selected
    }

    fun sending(): List<LearnEvent> = events.filter { it.state == LearnEvent.State.Sending }

    fun abort() {
        var changed = false
        for (i in events.indices) {
            if (events[i].state == LearnEvent.State.Sending) {
                events[i] = events[i].copy(state = LearnEvent.State.Pending)
                changed = true
            }
        }
        if (changed) publish()
    }

    fun fail(): Int {
        var count = 0
        for (i in events.indices) {
            if (events[i].state == LearnEvent.State.Sending) {
                events[i] = events[i].copy(state = LearnEvent.State.Pending)
                count++
            }
        }
        if (count > 0) publish()
        return count
    }

    fun finish(topicsBySeq: Map<Long, Set<String>>) {
        var changed = false
        for (i in events.indices) {
            val e = events[i]
            if (e.state == LearnEvent.State.Sending) {
                val merged = LinkedHashSet<String>(e.topics)
                topicsBySeq[e.seq]?.let(merged::addAll)
                events[i] = e.copy(
                    title = "",
                    text = "",
                    state = LearnEvent.State.Done,
                    topics = merged,
                )
                changed = true
            }
        }
        if (changed) publish()
    }

    fun remapTopic(from: String, into: String) {
        var changed = false
        for (i in events.indices) {
            val e = events[i]
            if (from in e.topics) {
                val next = LinkedHashSet<String>(e.topics)
                next.remove(from)
                next.add(into)
                events[i] = e.copy(topics = next)
                changed = true
            }
        }
        if (changed) publish()
    }

    fun forgetTopics(ids: Set<String>) {
        if (ids.isEmpty()) return
        var changed = false
        for (i in events.indices) {
            val e = events[i]
            if (e.topics.any { it in ids }) {
                events[i] = e.copy(topics = e.topics - ids)
                changed = true
            }
        }
        if (changed) publish()
    }

    fun purge(keep: (String) -> Boolean) {
        if (events.removeAll { !keep(it.packageName) }) {
            publish()
        }
    }

    fun clear() {
        events.clear()
        withdrawn.clear()
        publish()
    }

    private fun publish() {
        _state.value = Summary(
            total = events.size,
            pending = events.count { it.state == LearnEvent.State.Pending },
        )
    }

    companion object {
        const val LINE_BREAK = "\n"

        internal fun fingerprint(text: String): Long {
            val md = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            return ByteBuffer.wrap(md).long
        }
    }
}
