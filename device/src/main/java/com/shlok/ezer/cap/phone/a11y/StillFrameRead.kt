package com.shlok.ezer.cap.phone.a11y

import com.shlok.ezer.cap.phone.display.FrameMath

internal object StillFrameRead {
    const val POLL_MS = 120L
    const val STILL_CAP_MS = 1_200L
    const val ATTEMPTS = 2

    
    suspend fun <T : Any> read(now: () -> Long, sleep: suspend (Long) -> Unit, frame: () -> IntArray?, recognize: suspend () -> T?): T? {
        repeat(ATTEMPTS) {
            awaitStill(now, sleep, frame)
            val before = frame()
            val result = recognize() ?: return null
            if (!FrameMath.pageChanged(before, frame())) return result
        }
        return null
    }

    
    suspend fun awaitStill(now: () -> Long, sleep: suspend (Long) -> Unit, frame: () -> IntArray?): Boolean {
        val deadline = now() + STILL_CAP_MS
        var prev = frame() ?: return true
        while (true) {
            sleep(minOf(POLL_MS, (deadline - now()).coerceAtLeast(0)))
            val cur = frame() ?: return true
            if (!FrameMath.differs(prev, cur)) return true
            if (now() >= deadline) return false
            prev = cur
        }
    }
}
