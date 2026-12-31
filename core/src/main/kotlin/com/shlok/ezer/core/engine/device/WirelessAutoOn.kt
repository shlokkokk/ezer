package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.AutoOnBlock
import com.shlok.ezer.core.device.shell.AutoOnGate
import com.shlok.ezer.core.device.shell.AutoOnSkip
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Switches wireless debugging on by itself, a few times at most. [now] must be a clock that never jumps, otherwise a
 * corrected phone clock would stretch the waits.
 */
class WirelessAutoOn(
    private val wants: () -> Boolean,
    private val canWrite: () -> Boolean,
    private val read: () -> Boolean?,
    private val write: () -> Boolean,
    private val usable: () -> Boolean = { true },
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val settleMs: Long = 3_000L,
    private val pollMs: Long = 250L,
) {
    private val _blocked = MutableStateFlow<AutoOnBlock?>(null)
    val blocked: StateFlow<AutoOnBlock?> = _blocked.asStateFlow()

    @Volatile var refusal: String? = null
        private set

    /** True while the setting changes by our own hand. */
    @Volatile var writing: Boolean = false
        private set

    private var writes = 0
    private var lastWriteAt = 0L

    @Synchronized
    fun gate(wifi: Boolean): AutoOnGate {
        if (writes >= MAX_WRITES && _blocked.value == null) _blocked.value = AutoOnBlock.GaveUp
        return decide(wants(), canWrite(), wifi, _blocked.value, writes, if (writes == 0) 0L else now() - lastWriteAt, usable())
    }

    /** True when the switch stayed on. */
    suspend fun turnOn(): Boolean {
        if (_blocked.value != null) return false
        writing = true
        try {
            if (!wrote()) return false
            var waited = 0L
            while (true) {
                if (read() == false) {
                    // Android took it back: this Wi-Fi is not one the user allowed.
                    _blocked.value = AutoOnBlock.NotAllowedHere
                    return false
                }
                if (waited >= settleMs) return true
                delay(pollMs)
                waited += pollMs
            }
        } finally {
            writing = false
        }
    }

    @Synchronized
    fun reset() {
        _blocked.value = null
        refusal = null
        writes = 0
    }

    @Synchronized
    private fun wrote(): Boolean {
        writes++
        lastWriteAt = now()
        val done = try {
            write()
        } catch (e: Exception) {
            refusal = e.message ?: e.javaClass.simpleName
            false
        }
        if (!done) _blocked.value = AutoOnBlock.Refused
        return done
    }

    companion object {
        const val MAX_WRITES = 3
        private const val FIRST_GAP_MS = 10_000L
        private const val LONGEST_GAP_MS = 300_000L

        /** Wait after so many writes. */
        fun gapAfter(writes: Int): Long {
            var gap = if (writes <= 0) 0L else FIRST_GAP_MS
            for (i in 2..writes) if (gap < LONGEST_GAP_MS) gap *= 2
            return minOf(gap, LONGEST_GAP_MS)
        }

        fun decide(
            wants: Boolean,
            canWrite: Boolean,
            wifi: Boolean,
            blocked: AutoOnBlock?,
            writes: Int,
            sinceLastMs: Long,
            usable: Boolean = true,
        ): AutoOnGate {
            val skip = when {
                !wants -> AutoOnSkip.Declined
                !canWrite -> AutoOnSkip.NoPermission
                !usable -> AutoOnSkip.Unsupported
                blocked != null || writes >= MAX_WRITES -> AutoOnSkip.Blocked
                !wifi -> AutoOnSkip.NoWifi
                else -> null
            }
            if (skip != null) return AutoOnGate.Skip(skip)
            val left = gapAfter(writes) - maxOf(sinceLastMs, 0L)
            return if (left > 0) AutoOnGate.Wait(left) else AutoOnGate.Act
        }
    }
}
