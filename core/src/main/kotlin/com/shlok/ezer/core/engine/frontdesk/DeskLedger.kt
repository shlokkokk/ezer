package com.shlok.ezer.core.engine.frontdesk

data class DeskTaskEntry(
    val taskId: String,
    val title: String,
    val words: String,
    val at: Long,
)

class DeskLedger {
    private val entries = LinkedHashMap<String, DeskTaskEntry>()

    @Synchronized
    fun add(entry: DeskTaskEntry) {
        entries[entry.taskId] = entry
    }

    @Synchronized
    fun all(): List<DeskTaskEntry> = entries.values.toList()

    @Synchronized
    fun get(taskId: String): DeskTaskEntry? = entries[taskId]

    @Synchronized
    fun find(words: String, sinceMs: Long): DeskTaskEntry? {
        val target = words.trim()
        if (target.isEmpty()) return null
        return entries.values.lastOrNull { it.at >= sinceMs && it.words.trim() == target }
    }
}
