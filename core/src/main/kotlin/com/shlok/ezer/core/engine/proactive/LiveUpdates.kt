package com.shlok.ezer.core.engine.proactive

import java.util.Locale

/**
 * Tells news from a notification that keeps changing by itself, such as a map or a match score. Many posts of the same notification within a
 * minute make it live, and it stays so until it has been quiet for a while. Chats are never live, however fast they are.
 */
class LiveUpdates(private val capacity: Int = 200) {
    enum class Verdict { Normal, BecameLive, Live }

    private class Track {
        /** Times of the latest posts, always in order: Android can hand them over out of order. */
        val posts = ArrayDeque<Long>()
        var liveUntilMs = Long.MIN_VALUE
    }

    private val tracks = object : LinkedHashMap<String, Track>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Track>): Boolean = size > capacity
    }

    fun observe(record: NoticeRecord): Verdict {
        if (conversation(record)) return Verdict.Normal
        val at = record.postedAtMs
        val track = tracks.getOrPut(record.key, ::Track)
        // Far back in time: the clock was set, so what was counted means nothing now.
        if (track.posts.isNotEmpty() && at < track.posts.last() - WINDOW_MS) {
            track.posts.clear()
            track.liveUntilMs = Long.MIN_VALUE
        }
        val live = at <= track.liveUntilMs
        track.posts.count(at)
        if (!live && track.posts.size < if (record.silent) SILENT_POSTS else LOUD_POSTS) return Verdict.Normal
        track.liveUntilMs = maxOf(track.liveUntilMs, at + QUIET_MS)
        return if (live) Verdict.Live else Verdict.BecameLive
    }

    private fun ArrayDeque<Long>.count(at: Long) {
        if (at in this) return
        add(indexOfLast { it < at } + 1, at)
        while (first() < last() - WINDOW_MS || size > LOUD_POSTS) removeFirst()
    }

    fun ended(key: String) {
        tracks -= key
    }

    fun clear() = tracks.clear()

    companion object {
        const val WINDOW_MS = 60_000L
        const val SILENT_POSTS = 4
        const val LOUD_POSTS = 12
        const val QUIET_MS = 5 * 60_000L
        private val CONVERSATION_CATEGORIES = setOf("msg", "email", "social")

        internal fun conversation(r: NoticeRecord): Boolean =
            r.conversation || r.messages.isNotEmpty() || r.group != null || r.category?.lowercase(Locale.ROOT) in CONVERSATION_CATEGORIES
    }
}
