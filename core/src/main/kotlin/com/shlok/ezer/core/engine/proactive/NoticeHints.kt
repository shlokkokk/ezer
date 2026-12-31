package com.shlok.ezer.core.engine.proactive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A notification the model found important enough to tell the user about. */
data class NoticeHint(
    val key: String,
    val packageName: String,
    val postedAtMs: Long,
    val title: String,
    val text: String,
    val reason: String,
    val seen: Boolean = false,
)

/** How the hints of one app were received: looked at, or swiped away before that. */
data class HintFeedback(val seen: Int = 0, val dismissedUnseen: Int = 0)

class NoticeHints(private val limit: Int = LIMIT) {
    data class State(val list: List<NoticeHint> = emptyList(), val feedback: Map<String, HintFeedback> = emptyMap()) {
        val unseen: Int get() = list.count { !it.seen }
        val seenTotal: Int get() = feedback.values.sumOf(HintFeedback::seen)
        val dismissedUnseenTotal: Int get() = feedback.values.sumOf(HintFeedback::dismissedUnseen)
    }

    private val hints = HashMap<String, NoticeHint>()

    /** Up to which post of a notification the user is done with it. A newer one may be a hint again. */
    private val doneUntil = HashMap<String, Long>()
    private val feedback = HashMap<String, HintFeedback>()
    private val current = MutableStateFlow(State())
    val state: StateFlow<State> = current.asStateFlow()

    /** Brings the hints in line with what is on the screen and how it was judged. A notification not judged yet keeps the hint it had. */
    @Synchronized fun sync(records: List<NoticeRecord>, marks: Map<String, TriageMark>, triageOn: Boolean) {
        val here = records.mapTo(HashSet(), NoticeRecord::key)
        doneUntil.keys.retainAll(here)
        hints.keys.retainAll(if (triageOn) here else emptySet())
        if (triageOn) {
            for (r in records) {
                val mark = marks[r.key] as? TriageMark.Done ?: continue
                if (mark.postedAtMs != r.postedAtMs) continue
                if (mark.verdict.decision != TriageDecision.Surface) hints -= r.key else show(r, mark.verdict.reason)
            }
            hints.values.sortedByDescending(NoticeHint::postedAtMs).drop(limit).forEach { hints -= it.key; done(it) }
        }
        publish()
    }

    private fun show(r: NoticeRecord, reason: String) {
        val latest = maxOf(hints[r.key]?.postedAtMs ?: Long.MIN_VALUE, doneUntil[r.key] ?: Long.MIN_VALUE)
        if (latest < r.postedAtMs) hints[r.key] = NoticeHint(r.key, r.packageName, r.postedAtMs, r.title, r.said, reason)
    }

    private fun done(hint: NoticeHint) {
        doneUntil.merge(hint.key, hint.postedAtMs, ::maxOf)
    }

    /** The user swiped it away. It does not come back, even if the notification is still there for a moment. */
    @Synchronized fun dismissed(key: String) {
        val hint = hints.remove(key) ?: return
        done(hint)
        if (!hint.seen) count(hint, HintFeedback(dismissedUnseen = 1))
        publish()
    }

    /** The app took it back. That says nothing about the user, and the same thing may come again. */
    @Synchronized fun withdraw(key: String) {
        if (hints.remove(key) == null) return
        doneUntil -= key
        publish()
    }

    /** [shown] is what was on the page. A hint that changed since then has not been seen. */
    @Synchronized fun markSeen(shown: List<NoticeHint>) {
        val now = shown.mapNotNull { s -> hints[s.key]?.takeIf { !it.seen && it.postedAtMs == s.postedAtMs } }.distinctBy(NoticeHint::key)
        for (hint in now) {
            hints[hint.key] = hint.copy(seen = true)
            done(hint)
            count(hint, HintFeedback(seen = 1))
        }
        if (now.isNotEmpty()) publish()
    }

    private fun count(hint: NoticeHint, more: HintFeedback) {
        feedback.merge(hint.packageName, more) { a, b -> HintFeedback(a.seen + b.seen, a.dismissedUnseen + b.dismissedUnseen) }
    }

    private fun publish() {
        current.value = State(hints.values.sortedByDescending(NoticeHint::postedAtMs), feedback.toMap())
    }

    companion object {
        const val LIMIT = 50
    }
}
