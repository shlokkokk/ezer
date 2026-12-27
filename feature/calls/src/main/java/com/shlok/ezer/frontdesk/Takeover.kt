package com.shlok.ezer.frontdesk

import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.Handovers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** What Ezer is doing in one chat, in the chat itself and in the tasks it started. */
interface ChatWork {
    fun busy(conversation: String): Boolean
    fun stop(conversation: String)
}

/** A computer gets a chat only when Ezer has really stopped in it. */
internal class Takeover(private val handovers: Handovers, private val work: ChatWork, private val replying: (String) -> Boolean) {
    enum class Result { Yours, StillBusy, TakenBack }

    companion object {
        /** No AI gives up sooner by itself. A shorter wait was learned from a user who pressed stop. */
        private const val MIN_STOP_MS = 3_000L

        fun waitMs(holdMs: Long): Long = holdMs.coerceAtLeast(MIN_STOP_MS)
    }

    suspend fun take(id: String, caller: ExternalDesk.Caller, waitMs: Long, now: Long = System.currentTimeMillis()): Result {
        val before = handovers.state.value.held[id]
        // Held before Ezer is stopped, so nothing that waits in line can start in between.
        handovers.take(id, caller.key, caller.label, now)
        var stopped = false
        try {
            stopped = withTimeoutOrNull(waitMs) {
                work.stop(id)
                // An answer that was being written may still start a task, so stop goes on until it is quiet.
                while (replying(id) || work.busy(id)) {
                    delay(ExternalDeskEntry.DESK_RECHECK_MS)
                    work.stop(id)
                }
                true
            } == true
        } finally {
            // Also when the computer hung up while it waited: it never heard that the chat is its own.
            if (!stopped && before?.key != caller.key) handovers.giveBack(id, caller.key)
        }
        return when {
            !stopped -> Result.StillBusy
            handovers.state.value.held[id]?.key != caller.key -> Result.TakenBack
            else -> Result.Yours
        }
    }
}
