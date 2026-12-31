package com.shlok.ezer.core.engine.memory

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface TaskMemoryPersistence {
    fun load(): List<TaskMemory>
    fun save(items: List<TaskMemory>)
}

class TaskMemoryStore(
    private val persistence: TaskMemoryPersistence,
    val clock: () -> Long,
    private val ids: () -> String,
    val limit: Int = 200,
) {
    private val lock = Any()
    @Volatile private var loaded = false
    private val _items = MutableStateFlow<List<TaskMemory>>(emptyList())

    val items: StateFlow<List<TaskMemory>> = _items.asStateFlow()
    val available: Boolean get() = loaded

    init {
        reloadIfNeeded()
    }

    fun reloadIfNeeded(): Boolean = synchronized(lock) {
        if (loaded) return true
        try {
            _items.value = persistence.load()
            loaded = true
            true
        } catch (_: Exception) {
            false
        }
    }

    fun add(task: TaskMemory): Boolean = synchronized(lock) {
        if (!reloadIfNeeded()) return false
        val current = _items.value
        if (current.any { it.id == task.id }) return false
        val next = (current + task).sortedBy { it.createdAt }.takeLast(limit)
        commit(next)
        true
    }

    fun forget(id: String): Boolean = synchronized(lock) {
        if (!reloadIfNeeded()) return false
        val current = _items.value
        val next = current.filterNot { it.id == id }
        if (next.size == current.size) return false
        commit(next)
        true
    }

    fun clearAll() = synchronized(lock) {
        commit(emptyList())
        loaded = true
    }

    private fun commit(next: List<TaskMemory>) {
        persistence.save(next)
        _items.value = next
    }
}
