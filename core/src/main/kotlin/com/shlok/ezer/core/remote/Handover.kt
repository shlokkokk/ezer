package com.shlok.ezer.core.remote

import com.shlok.ezer.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * Who works on a chat: Ezer on the phone, or another AI on a computer that took it over. Never both.
 * Writing in the chat on the phone always wins, so nobody is locked out by a computer that went away.
 */
class Handovers(private val file: File) {
    @Serializable
    data class Holder(val key: String, val label: String, val sinceMs: Long)

    /** [offered] is the chat the user wants to go on with on a computer. [returned] are holders who do not know yet that they lost the chat. */
    @Serializable
    data class State(val held: Map<String, Holder> = emptyMap(), val offered: String? = null, val returned: Map<String, Holder> = emptyMap())

    private val _state = MutableStateFlow(load())
    val state: StateFlow<State> = _state.asStateFlow()

    fun held(conversation: String): Boolean = conversation in _state.value.held

    @Synchronized fun offer(conversation: String) = set(_state.value.copy(offered = conversation))

    /** Another holder of the same chat loses it and is told. */
    @Synchronized fun take(conversation: String, key: String, label: String, now: Long) {
        val s = _state.value
        val lost = s.held[conversation]?.takeIf { it.key != key }
        val returned = if (lost != null) s.returned + (conversation to lost) else s.returned.without(conversation, key)
        val held = (s.held + (conversation to Holder(key, label, now))).entries.sortedByDescending { it.value.sinceMs }.take(MAX).associate { it.toPair() }
        set(State(held, s.offered.takeIf { it != conversation }, returned))
    }

    /** The user goes on on the phone. */
    @Synchronized fun takeBack(conversation: String): Boolean {
        val s = _state.value
        val holder = s.held[conversation] ?: return false
        set(s.copy(held = s.held - conversation, returned = (s.returned + (conversation to holder)).entries.toList().takeLast(MAX).associate { it.toPair() }))
        return true
    }

    /** The computer is done with it. */
    @Synchronized fun giveBack(conversation: String, key: String) {
        val s = _state.value
        if (s.held[conversation]?.key == key) set(s.copy(held = s.held - conversation))
    }

    /** True once for a holder who lost the chat. */
    @Synchronized fun lost(conversation: String, key: String): Boolean {
        val s = _state.value
        if (s.returned[conversation]?.key != key) return false
        set(s.copy(returned = s.returned - conversation))
        return true
    }

    @Synchronized fun forget(conversation: String) {
        val s = _state.value
        val next = State(s.held - conversation, s.offered.takeIf { it != conversation }, s.returned - conversation)
        if (next != s) set(next)
    }

    private fun Map<String, Holder>.without(conversation: String, key: String) = if (this[conversation]?.key == key) this - conversation else this

    private fun set(next: State) {
        _state.value = next
        try {
            file.parentFile?.mkdirs()
            AtomicFiles.write(file, JSON.encodeToString(State.serializer(), next), durable = false)
        } catch (_: IOException) {
            // Still right until the app is closed. After that the phone works on it again, which is the safe side.
        }
    }

    private fun load(): State = runCatching { JSON.decodeFromString(State.serializer(), file.readText()) }.getOrDefault(State())

    private companion object {
        const val MAX = 50
        val JSON = Json { ignoreUnknownKeys = true }
    }
}
