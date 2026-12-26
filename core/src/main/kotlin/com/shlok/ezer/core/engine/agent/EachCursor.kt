package com.shlok.ezer.core.engine.agent

/**
 * Tracks seen and processed items during scroll-based `do_each` iteration.
 */
class ScrollCursor {
    private val seen = LinkedHashSet<String>()
    private val done = LinkedHashSet<String>()

    fun key(region: String, name: String): String = "$region|$name"

    fun markSeen(region: String, name: String): Boolean = seen.add(key(region, name))

    fun isDone(region: String, name: String): Boolean = key(region, name) in done

    fun markDone(region: String, name: String): Boolean {
        val k = key(region, name)
        seen.add(k)
        return done.add(k)
    }

    val seenCount: Int get() = seen.size
    val doneCount: Int get() = done.size

    fun reset() {
        seen.clear()
        done.clear()
    }
}
