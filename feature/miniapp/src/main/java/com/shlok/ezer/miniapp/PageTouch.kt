package com.shlok.ezer.miniapp

import android.os.SystemClock
import com.shlok.ezer.core.miniapp.PageCaller
import java.util.concurrent.atomic.AtomicLong

class PageTouch(private val now: () -> Long = SystemClock::uptimeMillis) : PageCaller {
    private val last = AtomicLong(NONE)

    fun touched() {
        last.set(now())
    }

    override fun takeTouch(): Boolean {
        val at = last.getAndSet(NONE)
        return at != NONE && now() - at in 0..WINDOW_MS
    }

    companion object {
        
        const val WINDOW_MS = 2_000L
        private const val NONE = Long.MIN_VALUE
    }
}
