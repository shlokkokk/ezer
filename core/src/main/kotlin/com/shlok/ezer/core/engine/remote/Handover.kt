package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.engine.workspace.FileSaver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

class Handovers(private val file: File) {
    @Serializable
    data class Holder(val key: String, val label: String, val sinceMs: Long)

    @Serializable
    data class State(
        val held: Map<String, Holder> = emptyMap(),
        val offered: String? = null,
        val returned: Map<String, Holder> = emptyMap(),
    )

    private val flow = MutableStateFlow(loadState())
    val state: StateFlow<State> = flow.asStateFlow()

    fun held(conversation: String): Boolean = flow.value.held.containsKey(conversation)

    @Synchronized
    fun offer(conversation: String?) {
        update(flow.value.copy(offered = conversation))
    }

    @Synchronized
    fun take(conversation: String, key: String, label: String, nowMs: Long) {
        val cur = flow.value
        val prev = cur.held[conversation]
        val newReturned = cur.returned.toMutableMap()
        if (prev != null && prev.key != key) {
            newReturned[conversation] = prev
        } else if (newReturned[conversation]?.key == key) {
            newReturned.remove(conversation)
        }
        val newHeld = cur.held.toMutableMap()
        newHeld[conversation] = Holder(key, label, nowMs)
        val sorted = newHeld.entries.sortedByDescending { it.value.sinceMs }
        val kept = LinkedHashMap<String, Holder>()
        for ((idx, entry) in sorted.withIndex()) {
            if (idx < MAX) {
                kept[entry.key] = entry.value
            } else {
                // Notify evicted holder instead of silently dropping it.
                newReturned[entry.key] = entry.value
            }
        }
        val trimmedReturned = trimReturned(newReturned)
        val newOffered = if (cur.offered == conversation) null else cur.offered
        update(State(held = kept, offered = newOffered, returned = trimmedReturned))
    }

    @Synchronized
    fun takeBack(conversation: String): Boolean {
        val cur = flow.value
        val prev = cur.held[conversation] ?: return false
        val newHeld = cur.held.toMutableMap().apply { remove(conversation) }
        val newReturned = cur.returned.toMutableMap().apply { put(conversation, prev) }
        update(cur.copy(held = newHeld, returned = trimReturned(newReturned)))
        return true
    }

    @Synchronized
    fun giveBack(conversation: String, key: String) {
        val cur = flow.value
        val prev = cur.held[conversation] ?: return
        if (prev.key != key) return
        val newHeld = cur.held.toMutableMap().apply { remove(conversation) }
        update(cur.copy(held = newHeld))
    }

    @Synchronized
    fun lost(conversation: String, key: String): Boolean {
        val cur = flow.value
        val ret = cur.returned[conversation] ?: return false
        if (ret.key != key) return false
        val newReturned = cur.returned.toMutableMap().apply { remove(conversation) }
        update(cur.copy(returned = newReturned))
        return true
    }

    @Synchronized
    fun forget(conversation: String) {
        val cur = flow.value
        if (!cur.held.containsKey(conversation) && !cur.returned.containsKey(conversation) && cur.offered != conversation) return
        val newHeld = cur.held.toMutableMap().apply { remove(conversation) }
        val newReturned = cur.returned.toMutableMap().apply { remove(conversation) }
        val newOffered = if (cur.offered == conversation) null else cur.offered
        update(State(held = newHeld, offered = newOffered, returned = newReturned))
    }

    private fun trimReturned(map: Map<String, Holder>): Map<String, Holder> {
        if (map.size <= MAX) return map
        val keysToKeep = map.keys.toList().takeLast(MAX).toSet()
        return map.filterKeys { it in keysToKeep }
    }

    private fun loadState(): State {
        if (!file.isFile) return State()
        return try {
            JSON.decodeFromString<State>(file.readText())
        } catch (_: Exception) {
            State()
        }
    }

    private fun update(next: State) {
        flow.value = next
        try {
            file.parentFile?.mkdirs()
            FileSaver.write(file, JSON.encodeToString(next).toByteArray(Charsets.UTF_8), durable = true)
        } catch (_: IOException) {
            // Holds until the app closes. The phone then works on the chat itself again, which is the safe side.
        }
    }

    companion object {
        const val MAX = 50
        private val JSON = Json { ignoreUnknownKeys = true }
    }
}
