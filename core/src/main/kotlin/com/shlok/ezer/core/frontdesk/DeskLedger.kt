package com.shlok.ezer.core.frontdesk

data class DeskTaskEntry(val taskId: String, val title: String, val words: String, val at: Long)

class DeskLedger {
    private val entries = mutableListOf<DeskTaskEntry>()

    @Synchronized
    fun add(entry: DeskTaskEntry) {
        entries += entry
    }

    @Synchronized
    fun all(): List<DeskTaskEntry> = entries.toList()

    @Synchronized
    fun get(taskId: String): DeskTaskEntry? = entries.firstOrNull { it.taskId == taskId }

    
    @Synchronized
    fun find(words: String, since: Long): DeskTaskEntry? {
        val key = words.trim()
        return entries.lastOrNull { it.at >= since && it.words.trim() == key }
    }
}
