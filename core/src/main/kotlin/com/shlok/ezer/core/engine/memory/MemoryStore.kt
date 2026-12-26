package com.shlok.ezer.core.engine.memory

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface Change {
    val undoToken: String

    data class Added(val item: MemoryItem, override val undoToken: String) : Change
    data class Updated(val item: MemoryItem, val before: MemoryItem, override val undoToken: String) : Change
    data class Forgot(val before: MemoryItem, override val undoToken: String) : Change
}

interface MemoryPersistence {
    fun load(): List<MemoryItem>
    fun save(items: List<MemoryItem>)
}

class MemoryRejected(val code: String) : Exception(code)

class MemoryStore(
    private val persistence: MemoryPersistence,
    val clock: () -> Long,
    private val ids: () -> String,
    val limit: Int = 500,
    val inferenceAllowed: () -> Boolean = { false },
) {
    private val lock = Any()
    @Volatile private var loaded = false
    private val _items = MutableStateFlow<List<MemoryItem>>(emptyList())
    private val undos = LinkedHashMap<String, Change>()

    val items: StateFlow<List<MemoryItem>> = _items.asStateFlow()
    val available: Boolean get() = loaded

    init {
        reloadIfNeeded()
    }

    fun reloadIfNeeded(): Boolean = synchronized(lock) {
        if (loaded) return true
        try {
            val raw = persistence.load()
            val migrated = raw.map { item ->
                if (item.status == MemoryStatus.pending) item.copy(status = MemoryStatus.active) else item
            }
            if (migrated != raw) {
                persistence.save(migrated)
            }
            _items.value = migrated
            loaded = true
            true
        } catch (_: Exception) {
            false
        }
    }

    fun add(
        kind: MemoryKind,
        content: String,
        keywords: List<String>,
        source: MemorySource,
        userAsked: Boolean = false,
    ): Result<Change.Added> = synchronized(lock) {
        if (!reloadIfNeeded()) return Result.failure(MemoryRejected("unavailable"))
        val text = clean(content)
        if (text.isEmpty() || text.length > MAX_CONTENT) return Result.failure(MemoryRejected("too_long"))
        val cleanKw = cleanKeywords(keywords)
        if (!userAsked && isSensitive(text, cleanKw, source.quote)) {
            return Result.failure(MemoryRejected("sensitive"))
        }
        val current = _items.value
        if (current.size >= limit) return Result.failure(MemoryRejected("memory_full"))
        val id = ids()
        if (current.any { it.id == id }) return Result.failure(MemoryRejected("duplicate_id"))
        val token = ids()
        if (token == id || current.any { it.id == token }) return Result.failure(MemoryRejected("duplicate_id"))
        val now = clock()
        val item = MemoryItem(
            id = id,
            kind = kind,
            content = text,
            keywords = cleanKw,
            source = source,
            status = MemoryStatus.active,
            pinned = false,
            createdAt = now,
            updatedAt = now,
            lastUsedAt = null,
            useCount = 0,
            replaces = null,
        )
        commit(current + item)
        val change = Change.Added(item, token)
        recordUndo(change)
        Result.success(change)
    }

    fun update(
        id: String,
        content: String,
        keywords: List<String>?,
        source: MemorySource,
        userAsked: Boolean = false,
    ): Result<Change.Updated> = synchronized(lock) {
        if (!reloadIfNeeded()) return Result.failure(MemoryRejected("unavailable"))
        val current = _items.value
        val index = current.indexOfFirst { it.id == id }
        if (index < 0) return Result.failure(MemoryRejected("not_found"))
        val before = current[index]
        val text = clean(content)
        if (text.isEmpty() || text.length > MAX_CONTENT) return Result.failure(MemoryRejected("too_long"))
        val cleanKw = keywords?.let(::cleanKeywords) ?: before.keywords
        if (!userAsked && isSensitive(text, cleanKw, source.quote)) {
            return Result.failure(MemoryRejected("sensitive"))
        }
        val token = ids()
        if (current.any { it.id == token }) return Result.failure(MemoryRejected("duplicate_id"))
        val replaces = if (before.status == MemoryStatus.pending || text == before.content) {
            before.replaces
        } else {
            before.content
        }
        val updated = before.copy(
            content = text,
            keywords = cleanKw,
            source = source,
            status = MemoryStatus.active,
            updatedAt = clock(),
            replaces = replaces,
        )
        val next = current.toMutableList().apply { set(index, updated) }
        commit(next)
        val change = Change.Updated(updated, before, token)
        recordUndo(change)
        Result.success(change)
    }

    fun forget(id: String): Result<Change.Forgot> = synchronized(lock) {
        if (!reloadIfNeeded()) return Result.failure(MemoryRejected("unavailable"))
        val current = _items.value
        val before = current.firstOrNull { it.id == id } ?: return Result.failure(MemoryRejected("not_found"))
        val token = ids()
        if (current.any { it.id == token }) return Result.failure(MemoryRejected("duplicate_id"))
        commit(current.filterNot { it.id == id })
        val change = Change.Forgot(before, token)
        recordUndo(change)
        Result.success(change)
    }

    fun undo(token: String): Boolean = synchronized(lock) {
        if (!loaded) return false
        val change = undos[token] ?: return false
        val current = _items.value
        val next = when (change) {
            is Change.Added -> {
                val now = current.firstOrNull { it.id == change.item.id } ?: return false
                if (!samePayload(now, change.item)) return false
                current.filterNot { it.id == change.item.id }
            }
            is Change.Updated -> {
                val idx = current.indexOfFirst { it.id == change.item.id }
                if (idx < 0) return false
                val now = current[idx]
                if (!samePayload(now, change.item)) return false
                val restored = change.before.copy(
                    useCount = now.useCount,
                    lastUsedAt = now.lastUsedAt,
                    pinned = now.pinned,
                )
                current.toMutableList().apply { set(idx, restored) }
            }
            is Change.Forgot -> {
                if (current.any { it.id == change.before.id }) return false
                current + change.before
            }
        }
        commit(next)
        undos.remove(token)
        true
    }

    fun setPinned(id: String, pinned: Boolean) {
        synchronized(lock) {
            if (!loaded) return
            val current = _items.value
            val idx = current.indexOfFirst { it.id == id }
            if (idx < 0) return
            val next = current.toMutableList().apply { set(idx, current[idx].copy(pinned = pinned)) }
            commit(next)
        }
    }

    fun markUsed(ids: List<String>) {
        synchronized(lock) {
            if (!loaded || ids.isEmpty()) return
            val wanted = ids.toSet()
            val now = clock()
            val next = _items.value.map { item ->
                if (item.id in wanted) item.copy(lastUsedAt = now, useCount = item.useCount + 1) else item
            }
            commit(next)
        }
    }

    fun clearAll() = synchronized(lock) {
        commit(emptyList())
        undos.clear()
        loaded = true
    }

    private fun commit(next: List<MemoryItem>) {
        persistence.save(next)
        _items.value = next
    }

    private fun recordUndo(change: Change) {
        undos[change.undoToken] = change
        while (undos.size > UNDO_KEEP) {
            val firstKey = undos.entries.first().key
            undos.remove(firstKey)
        }
    }

    private fun samePayload(a: MemoryItem, b: MemoryItem): Boolean =
        a.content == b.content && a.keywords == b.keywords && a.source == b.source

    private fun cleanKeywords(raw: List<String>): List<String> =
        raw.map(::clean).filter { it.isNotEmpty() }.distinct().take(MAX_KEYWORDS)

    private fun isSensitive(content: String, keywords: List<String>, quote: String?): Boolean =
        SensitiveFilter.hit(content) != null ||
            keywords.any { SensitiveFilter.hit(it) != null } ||
            (quote != null && SensitiveFilter.hit(quote) != null)

    companion object {
        const val MAX_CONTENT = 200
        const val MAX_KEYWORDS = 8
        const val UNDO_KEEP = 50
        private val WHITESPACE = Regex("\\s+")

        fun storedLength(content: String): Int = clean(content).length

        private fun clean(s: String): String = WHITESPACE.replace(s.trim(), " ")
    }
}
