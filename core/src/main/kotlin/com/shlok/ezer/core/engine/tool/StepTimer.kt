package com.shlok.ezer.core.engine.tool

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLongArray
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Where the time of one step goes. Time inside a part that is already being counted belongs to that part, so no moment counts twice. */
class StepTimer(private val nanoTime: () -> Long = System::nanoTime) : AbstractCoroutineContextElement(StepTimer) {
    enum class Part { Settle, Type, Read, Shot, Ocr, Gesture }

    private val spent = AtomicLongArray(Part.entries.size)

    fun ms(part: Part): Long = spent.get(part.ordinal) / NANOS_PER_MS
    val settleMs: Long get() = ms(Part.Settle)
    val typeMs: Long get() = ms(Part.Type)

    /** Says that [timer] is counting further out. */
    private class Counting(val timer: StepTimer) : AbstractCoroutineContextElement(Counting) {
        companion object Key : CoroutineContext.Key<Counting>
    }

    companion object Key : CoroutineContext.Key<StepTimer> {
        private const val NANOS_PER_MS = 1_000_000

        suspend fun <T> measure(part: Part, block: suspend () -> T): T {
            val context = currentCoroutineContext()
            val timer = context[StepTimer]
            if (timer == null || context[Counting]?.timer === timer) return block()
            val from = timer.nanoTime()
            try {
                return withContext(Counting(timer)) { block() }
            } finally {
                timer.spent.addAndGet(part.ordinal, timer.nanoTime() - from)
            }
        }

        suspend fun <T> settle(block: suspend () -> T): T = measure(Part.Settle, block)
        suspend fun <T> typing(block: suspend () -> T): T = measure(Part.Type, block)
    }
}
