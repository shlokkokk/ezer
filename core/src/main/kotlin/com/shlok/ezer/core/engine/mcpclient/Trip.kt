package com.shlok.ezer.core.engine.mcpclient

import java.util.concurrent.atomic.AtomicReference

/**
 * Whether one request has left the phone. Sending and giving up exclude each other, so "it was never sent" is certain
 * and the request may then go out again on another link without running anything twice.
 */
internal class Trip {
    private enum class Stage { Waiting, Leaving, GivenUp }

    private val stage = AtomicReference(Stage.Waiting)
    @Volatile var leftAtNanos = 0L
        private set
    @Volatile var delivered = false
        private set

    val left: Boolean get() = stage.get() == Stage.Leaving

    /** To be asked right before the first byte. False: nobody waits any more or it is out already, do not send. */
    fun leave(): Boolean {
        val now = System.nanoTime()
        return stage.compareAndSet(Stage.Waiting, Stage.Leaving).also { if (it) leftAtNanos = now }
    }

    fun arrived() { delivered = true }

    /** True when nothing was sent, and then nothing will be. */
    fun giveUp(): Boolean = stage.compareAndSet(Stage.Waiting, Stage.GivenUp) || stage.get() == Stage.GivenUp
}
