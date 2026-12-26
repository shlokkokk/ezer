package com.shlok.ezer.core.engine.proactive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NoticeHint(
    val key: String,
    val packageName: String,
    val postedAtMs: Long,
    val title: String,
    val text: String,
    val reason: String,
    val seen: Boolean = false,
)

data class HintFeedback(
    val seen: Int = 0,
    val dismissedUnseen: Int = 0,
)

class NoticeHints(private val limit: Int = LIMIT) {
    data class State(
        val list: List<NoticeHint> = emptyList(),
        val feedback: Map<String, HintFeedback> = emptyMap(),
    ) {
        val unseen: Int get() = list.count { !it.seen }
        val seenTotal: Int get() = feedback.values.sumOf { it.seen }
        val dismissedUnseenTotal: Int get() = feedback.values.sumOf { it.dismissedUnseen }
    }

    private val hints = LinkedHashMap<String, NoticeHint>()
    private val acked = HashMap<String, Long>()
    private val feedback = HashMap<String, HintFeedback>()

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Synchronized
    fun sync(records: List<NoticeRecord>, marks: Map<String, TriageMark>, triageOn: Boolean) {
        val liveKeys = records.mapTo(HashSet()) { it.key }
        hints.keys.retainAll(liveKeys)
        acked.keys.retainAll(liveKeys)

        if (!triageOn) {
            hints.clear()
            publish()
            return
        }

        for (r in records) {
            val m = marks[r.key]
            if (m !is TriageMark.Done || m.postedAtMs != r.postedAtMs || m.verdict.decision != TriageDecision.Surface) {
                continue
            }
            val ackAt = acked[r.key]
            if (ackAt != null && r.postedAtMs <= ackAt) {
                continue
            }
            val existing = hints[r.key]
            if (existing != null && existing.postedAtMs == r.postedAtMs) {
                continue
            }
            hints[r.key] = NoticeHint(
                key = r.key,
                packageName = r.packageName,
                postedAtMs = r.postedAtMs,
                title = r.title,
                text = r.said,
                reason = m.verdict.reason,
                seen = false,
            )
        }
        trim()
        publish()
    }

    @Synchronized
    fun dismissed(key: String) {
        val h = hints.remove(key)
        if (h != null) {
            // Fix for Sure bug #1: preserve acked timestamp so a dismissed hint
            // does not reappear on subsequent sync() calls.
            acked[key] = maxOf(acked[key] ?: Long.MIN_VALUE, h.postedAtMs)
            if (!h.seen) {
                val prev = feedback[h.packageName] ?: HintFeedback()
                feedback[h.packageName] = prev.copy(dismissedUnseen = prev.dismissedUnseen + 1)
            }
        }
        publish()
    }

    @Synchronized
    fun withdraw(key: String) {
        hints.remove(key)
        publish()
    }

    @Synchronized
    fun markSeen(shown: List<NoticeHint>) {
        var changed = false
        for (item in shown) {
            val cur = hints[item.key] ?: continue
            if (!cur.seen && cur.postedAtMs == item.postedAtMs) {
                hints[item.key] = cur.copy(seen = true)
                acked[cur.key] = maxOf(acked[cur.key] ?: Long.MIN_VALUE, cur.postedAtMs)
                val prev = feedback[cur.packageName] ?: HintFeedback()
                feedback[cur.packageName] = prev.copy(seen = prev.seen + 1)
                changed = true
            }
        }
        if (changed) publish()
    }

    private fun trim() {
        if (hints.size <= limit) return
        val sorted = hints.values.sortedByDescending { it.postedAtMs }
        for (i in limit until sorted.size) {
            val dropped = sorted[i]
            hints.remove(dropped.key)
            acked[dropped.key] = maxOf(acked[dropped.key] ?: Long.MIN_VALUE, dropped.postedAtMs)
        }
    }

    private fun publish() {
        val ordered = hints.values.sortedByDescending { it.postedAtMs }
        _state.value = State(list = ordered, feedback = feedback.toMap())
    }

    companion object {
        const val LIMIT = 50
    }
}
