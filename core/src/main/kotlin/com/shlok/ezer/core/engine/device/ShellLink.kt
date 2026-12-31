package com.shlok.ezer.core.engine.device

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One user's view of the helper: follows it while bound, asks for a new one when it is lost, releases the last one once. */
class ShellLink<T : Any>(
    private val source: StateFlow<T?>,
    private val scope: CoroutineScope,
    private val release: (T) -> Unit,
    private val need: () -> Unit,
) {
    private val lock = Any()
    private val _shell = MutableStateFlow<T?>(null)
    val shell: StateFlow<T?> = _shell.asStateFlow()
    private val _dropped = MutableStateFlow(false)
    val dropped: StateFlow<Boolean> = _dropped.asStateFlow()
    private var following: Job? = null

    fun bind() {
        synchronized(lock) {
            if (following != null) return
            following = scope.launch { source.collect(::follow) }
        }
        if (source.value == null) need()
    }

    fun unbind() {
        val last = synchronized(lock) {
            following?.cancel() ?: return
            following = null
            _dropped.value = false
            _shell.value.also { _shell.value = null }
        }
        if (last != null) release(last)
    }

    fun reconnect() {
        if (synchronized(lock) { following != null } && source.value == null) need()
    }

    private fun follow(now: T?) {
        val lost = synchronized(lock) {
            if (following == null) return
            val had = _shell.value != null
            _shell.value = now
            _dropped.value = now == null && (had || _dropped.value)
            had && now == null
        }
        if (lost) need()
    }
}
