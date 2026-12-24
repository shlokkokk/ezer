package com.shlok.ezer.diag

import android.os.Debug
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Notes when the screen stands still, and what the main thread was doing. Android itself only reports a freeze of 5 seconds,
 * and only when the user touches the screen. Runs while a page is visible.
 */
class FreezeWatch internal constructor(
    private val limitMs: Long,
    private val post: (Runnable) -> Unit,
    private val stack: () -> Array<StackTraceElement>,
    private val ignore: () -> Boolean,
) {
    constructor() : this(LIMIT_MS, { Handler(Looper.getMainLooper()).post(it) }, { Looper.getMainLooper().thread.stackTrace }, Debug::isDebuggerConnected)

    private var thread: Thread? = null

    @Synchronized fun start() {
        if (thread == null) thread = Thread(::watch, "ezer-freeze-watch").apply { isDaemon = true; start() }
    }

    @Synchronized fun stop() {
        thread?.interrupt()
        thread = null
    }

    private fun watch() {
        try {
            while (!Thread.currentThread().isInterrupted) {
                val answered = CountDownLatch(1)
                val asked = System.nanoTime()
                post { answered.countDown() }
                if (!answered.await(limitMs, TimeUnit.MILLISECONDS) && !ignore()) {
                    EzerLog.w(TAG, "the screen stands still for $limitMs ms" + stack().take(FRAMES).joinToString("") { "\n    at $it" })
                    answered.await()
                    EzerLog.w(TAG, "the screen moves again after ${TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - asked)} ms")
                }
                answered.await()
                Thread.sleep(limitMs)
            }
        } catch (_: InterruptedException) {
            // Stopped: no page is visible any more.
        }
    }

    private companion object {
        const val TAG = "EzerFreeze"
        const val LIMIT_MS = 2_000L
        const val FRAMES = 20
    }
}
