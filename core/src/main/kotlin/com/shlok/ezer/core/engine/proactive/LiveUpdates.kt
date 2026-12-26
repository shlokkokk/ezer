package com.shlok.ezer.core.engine.proactive

class LiveUpdates(private val capacity: Int = 200) {
    enum class Verdict { Normal, BecameLive, Live }

    private class Track(
        var lastPostedAtMs: Long = Long.MIN_VALUE,
        val posts: ArrayDeque<Long> = ArrayDeque(),
        var liveUntilMs: Long = Long.MIN_VALUE,
    )

    private val tracks = object : LinkedHashMap<String, Track>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Track>?): Boolean =
            size > capacity
    }

    fun observe(record: NoticeRecord): Verdict {
        if (conversation(record)) return Verdict.Normal
        val at = record.postedAtMs
        val t = tracks.getOrPut(record.key) { Track(lastPostedAtMs = at) }
        val wasLive = t.liveUntilMs > Long.MIN_VALUE && at <= t.liveUntilMs

        if (at > t.lastPostedAtMs) {
            t.lastPostedAtMs = at
        }

        val cutoff = t.lastPostedAtMs - WINDOW_MS
        while (t.posts.isNotEmpty() && t.posts.first() < cutoff) {
            t.posts.removeFirst()
        }

        // Insert in sorted order if within the active window and not already present.
        if (at >= cutoff && !t.posts.contains(at)) {
            if (t.posts.isEmpty() || at >= t.posts.last()) {
                t.posts.addLast(at)
            } else {
                val sorted = ArrayList<Long>(t.posts.size + 1)
                var inserted = false
                for (p in t.posts) {
                    if (!inserted && at < p) {
                        sorted.add(at)
                        inserted = true
                    }
                    sorted.add(p)
                }
                if (!inserted) sorted.add(at)
                t.posts.clear()
                t.posts.addAll(sorted)
            }
        }

        if (wasLive) {
            t.liveUntilMs = maxOf(t.liveUntilMs, at + QUIET_MS)
            return Verdict.Live
        }

        val threshold = if (record.silent) SILENT_POSTS else LOUD_POSTS
        if (t.posts.size >= threshold) {
            t.liveUntilMs = t.lastPostedAtMs + QUIET_MS
            return Verdict.BecameLive
        }
        return Verdict.Normal
    }

    fun ended(key: String) {
        tracks.remove(key)
    }

    fun clear() {
        tracks.clear()
    }

    companion object {
        const val WINDOW_MS = 60_000L
        const val SILENT_POSTS = 4
        const val LOUD_POSTS = 12
        const val QUIET_MS = 5L * 60_000L

        private val CONVERSATION_CATEGORIES = setOf("msg", "email", "social")

        internal fun conversation(record: NoticeRecord): Boolean =
            record.conversation ||
                record.messages.isNotEmpty() ||
                record.group != null ||
                (record.category != null && record.category.lowercase() in CONVERSATION_CATEGORIES)
    }
}
