package com.shlok.ezer.core.engine.screen.sight

import java.util.UUID

/** A place on the screen, 0 to 999. */
data class Point(val x: Int, val y: Int)

/** Places found by sight, each with what the screen looked like then. Only the last [capacity] are known. */
class LocateRegistry(private val capacity: Int = 20) {
    private class Entry(val snapshotId: String, val point: Point, val look: Long)

    private var last = 0
    private val entries = LinkedHashMap<String, Entry>()

    /** The name of the place and that of the look it belongs to. */
    fun put(x: Int, y: Int, look: Long): Pair<String, String> {
        val ref = "@v${++last}"
        val entry = Entry("loc_${UUID.randomUUID()}", Point(x, y), look)
        entries[ref] = entry
        while (entries.size > capacity) entries.remove(entries.keys.first())
        return ref to entry.snapshotId
    }

    fun get(ref: String, snapshotId: String): Pair<Point, Long>? = entries[ref]?.takeIf { it.snapshotId == snapshotId }?.let { it.point to it.look }

    /** Whether [snapshotId] is the look something was found in. */
    fun knows(snapshotId: String): Boolean = entries.values.any { it.snapshotId == snapshotId }

    fun has(ref: String): Boolean = ref in entries

    fun clear() = entries.clear()
}
