package com.shlok.ezer.core.engine.proactive

import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the user did with a notification. */
enum class LearnOutcome { None, Opened, Dismissed }

/** One notification waiting to be learned from. Its words are wiped as soon as that is done; only the [topics] stay, to count an [outcome]. */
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
    val sig: Long = 0,
    val group: Boolean? = null,
    /** When the same words were last seen again. */
    val seenAtMs: Long = postedAtMs,
    val titleIsSpeaker: Boolean = false,
) {
    enum class State { Pending, Sending, Done }
}

/** Notifications on their way to the model. Only in memory. One batch at a time. */
class LearnBuffer(private val capacity: Int = LearnTuning.BUFFER_CAP) {
    data class Summary(val total: Int = 0, val pending: Int = 0)

    private val events = ArrayList<LearnEvent>()

    /** Notifications the app took back itself. That they went away then says nothing about the user. */
    private val withdrawn = HashSet<String>()
    private var lastSeq = 0L
    private val summary = MutableStateFlow(Summary())
    val state: StateFlow<Summary> = summary.asStateFlow()

    val pendingCount: Int get() = events.count(::pending)

    private fun pending(e: LearnEvent) = e.state == LearnEvent.State.Pending

    private fun inFlight(e: LearnEvent) = e.state == LearnEvent.State.Sending

    /**
     * Takes in a notification, or only its [newMessages] when it is a chat. The same words again are not taken in twice. Secrets were sorted out
     * before; this is the last door before a model, so it looks again.
     */
    fun capture(record: NoticeRecord, newMessages: List<NoticeMessage> = emptyList()): Boolean {
        val title = NoticeFilter.clean(record.title, LearnTuning.TITLE_MAX)
        val text = NoticeFilter.clean(if (newMessages.isEmpty()) record.said else newest(newMessages), LearnTuning.TEXT_MAX)
        if (title.isEmpty() && text.isEmpty() || NoticeFilter.holdsSecret(record)) return false
        val sig = fingerprint("$title\u0000$text")
        val same = events.indexOfLast { it.sig == sig && it.key == record.key }
        if (same >= 0) {
            val seenAt = events[same].seenAtMs
            if (abs(record.postedAtMs - seenAt) < LearnTuning.REPEAT_WINDOW_MS) {
                // Something repeated all day long is still one thing, so the window moves along.
                events[same] = events[same].copy(seenAtMs = maxOf(seenAt, record.postedAtMs))
                return false
            }
        }
        withdrawn -= record.key
        events += LearnEvent(
            seq = ++lastSeq, key = record.key, packageName = record.packageName, postedAtMs = record.postedAtMs, title = title, text = text,
            sig = sig, group = record.group, titleIsSpeaker = record.titleIsSpeaker,
        )
        makeRoom()
        publish()
        return true
    }

    /** As many of the newest messages as fit, in the order they were written. */
    private fun newest(messages: List<NoticeMessage>): String {
        val lines = ArrayDeque<String>()
        var room = LearnTuning.TEXT_MAX
        for (m in messages.asReversed()) {
            val line = NoticeFilter.clean(if (m.sender == null) m.text else "${m.sender}: ${m.text}", LearnTuning.TEXT_MAX)
            if (line.isEmpty()) continue
            val needed = line.length + if (lines.isEmpty()) 0 else BETWEEN.length
            if (lines.size == LearnTuning.NEW_LINES_MAX || needed > room) break
            lines.addFirst(line)
            room -= needed
        }
        return lines.joinToString(BETWEEN)
    }

    /** Finished events go first, then waiting ones. A batch in flight is never touched. */
    private fun makeRoom() {
        while (events.size > capacity) {
            val oldest = events.indexOfFirst { it.state == LearnEvent.State.Done }.takeIf { it >= 0 } ?: events.indexOfFirst(::pending)
            if (oldest < 0) return
            events.removeAt(oldest)
        }
    }

    /** Remembers what the user did with the latest notification of [key]. Returns the topics it should count for now; later ones get it with the batch. */
    fun outcome(key: String, outcome: LearnOutcome): Set<String> {
        if (withdrawn.remove(key) || outcome == LearnOutcome.None) return emptySet()
        val i = events.indexOfLast { it.key == key }
        val event = events.getOrNull(i)?.takeIf { it.outcome == LearnOutcome.None } ?: return emptySet()
        events[i] = event.copy(outcome = outcome)
        return if (event.state == LearnEvent.State.Done) event.topics else emptySet()
    }

    /** The app that is ready for a batch: enough waiting, or waiting long enough. The one that waits the longest goes first. */
    fun due(nowMs: Long, eligible: (String) -> Boolean): String? =
        events.filter { pending(it) && eligible(it.packageName) }.groupBy(LearnEvent::packageName)
            .mapValues { (_, waiting) -> waiting.size to waiting.minOf(LearnEvent::postedAtMs) }
            .filterValues { (count, since) -> count >= LearnTuning.DUE_COUNT || nowMs - since >= LearnTuning.DUE_AGE_MS }
            .minByOrNull { (_, waiting) -> waiting.second }?.key

    /** The app took [key] back: what was posted since [sinceMs] and is still waiting is not learned from. */
    fun forgetKey(key: String, sinceMs: Long): Boolean {
        withdrawn += key
        return events.removeAll { it.key == key && pending(it) && it.postedAtMs >= sinceMs }.also { if (it) publish() }
    }

    /** Starts a batch with the oldest waiting events of an app. */
    fun begin(packageName: String): List<LearnEvent> {
        check(events.none(::inFlight)) { "a batch is already in flight" }
        val batch = events.filter { pending(it) && it.packageName == packageName }.sortedWith(IN_TIME).take(LearnTuning.BATCH_MAX)
            .mapTo(HashSet(), LearnEvent::seq)
        change({ it.seq in batch }) { it.copy(state = LearnEvent.State.Sending) }
        return sending()
    }

    fun sending(): List<LearnEvent> = events.filter(::inFlight).sortedWith(IN_TIME)

    /** The batch goes back to waiting. */
    fun abort() = change(::inFlight) { it.copy(state = LearnEvent.State.Pending) }

    /** The batch is given up. Returns how many events are lost. */
    fun fail(): Int {
        val lost = events.count(::inFlight)
        events.removeAll(::inFlight)
        publish()
        return lost
    }

    fun finish(topicsBySeq: Map<Long, Set<String>>) =
        change(::inFlight) { it.copy(state = LearnEvent.State.Done, title = "", text = "", topics = topicsBySeq[it.seq].orEmpty()) }

    fun remapTopic(from: String, into: String) = change({ from in it.topics }) { it.copy(topics = it.topics - from + into) }

    fun forgetTopics(ids: Set<String>) = change({ e -> e.topics.any(ids::contains) }) { it.copy(topics = it.topics - ids) }

    fun purge(keep: (String) -> Boolean) {
        if (events.removeAll { !inFlight(it) && !keep(it.packageName) }) publish()
    }

    fun clear() {
        events.clear()
        publish()
    }

    private inline fun change(which: (LearnEvent) -> Boolean, to: (LearnEvent) -> LearnEvent) {
        for (i in events.indices) if (which(events[i])) events[i] = to(events[i])
        publish()
    }

    private fun publish() {
        summary.value = Summary(events.size, pendingCount)
    }

    private companion object {
        const val BETWEEN = " / "
        val IN_TIME = compareBy(LearnEvent::postedAtMs, LearnEvent::seq)

        fun fingerprint(s: String): Long = ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(s.toByteArray())).long
    }
}
