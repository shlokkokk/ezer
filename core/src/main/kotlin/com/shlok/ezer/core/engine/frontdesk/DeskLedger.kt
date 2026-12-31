package com.shlok.ezer.core.engine.frontdesk

/** A task that was started from a conversation. [words]: what the user said for it. */
data class DeskTaskEntry(val taskId: String, val title: String, val words: String, val at: Long)

/** The tasks of one conversation, in the order they were started. */
class DeskLedger {
    private val entries = ArrayList<DeskTaskEntry>()

    @Synchronized fun add(entry: DeskTaskEntry) {
        entries.add(entry)
    }

    @Synchronized fun all(): List<DeskTaskEntry> = ArrayList(entries)

    @Synchronized fun get(taskId: String): DeskTaskEntry? = entries.find { it.taskId == taskId }

    /** The last task started for exactly these words, not before [since]. */
    @Synchronized fun find(words: String, since: Long): DeskTaskEntry? =
        entries.findLast { it.at >= since && it.words.trim() == words.trim() }
}
