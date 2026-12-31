package com.shlok.ezer.core.engine.net

import kotlinx.coroutines.delay

/** How long to leave a service alone after it said "too many requests". Lives as long as its owner, nothing is saved. */
internal class RateLimits(private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private class State(var until: Long? = null, var limits: Int = 0)

    private val states = HashMap<String, State>()

    /** Waits until the cooldown of [key] is over, also when it grows meanwhile. */
    suspend fun awaitClear(key: String) {
        while (true) {
            val until = synchronized(states) { states[key]?.until } ?: return
            delay((until - clock()).coerceAtLeast(0))
            synchronized(states) {
                val state = states[key] ?: return
                if (state.until == until) state.until = null
            }
        }
    }

    fun remainingMs(key: String): Long = synchronized(states) { remaining(states[key]) }

    /** Gives the time that is really left: a short wait never shortens a longer one that already runs. */
    fun reportRateLimited(key: String, retryAfterMs: Long?): Long = synchronized(states) {
        val state = states.getOrPut(key, ::State)
        val wait = if (retryAfterMs != null) {
            state.limits = 0
            retryAfterMs.coerceIn(MIN_WAIT_MS, MAX_SERVER_WAIT_MS)
        } else {
            val doubled = MIN_WAIT_MS shl state.limits.coerceAtMost(6)
            state.limits++
            doubled.coerceAtMost(MAX_WAIT_MS)
        }
        val left = maxOf(wait, remaining(state))
        state.until = clock() + left
        left
    }

    /** During a cooldown nothing new is sent, so a success then belongs to an older request and says nothing. */
    fun reportSuccess(key: String): Unit = synchronized(states) {
        if (remaining(states[key]) == 0L) states.remove(key)
    }

    private fun remaining(state: State?): Long = state?.until?.let { (it - clock()).coerceAtLeast(0) } ?: 0

    private companion object {
        const val MIN_WAIT_MS = 1_000L
        const val MAX_SERVER_WAIT_MS = 30_000L
        const val MAX_WAIT_MS = 60_000L
    }
}
