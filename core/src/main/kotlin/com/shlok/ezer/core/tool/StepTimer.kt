package com.shlok.ezer.core.tool

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

class StepTimer(private val nanoTime: () -> Long = System::nanoTime) : AbstractCoroutineContextElement(StepTimer) {
    enum class Part { Settle, Type, Read, Shot, Ocr, Gesture }

    private val spent = Array(Part.entries.size) { AtomicLong() }
    private val depth = AtomicInteger()

    fun ms(part: Part): Long = spent[part.ordinal].get()
    val settleMs: Long get() = ms(Part.Settle)
    val typeMs: Long get() = ms(Part.Type)

    companion object Key : CoroutineContext.Key<StepTimer> {
        
        suspend fun <T> measure(part: Part, block: suspend () -> T): T {
            val t = coroutineContext[StepTimer] ?: return block()
            if (t.depth.getAndIncrement() > 0) return try { block() } finally { t.depth.decrementAndGet() }
            val start = t.nanoTime()
            try {
                return block()
            } finally {
                t.spent[part.ordinal].addAndGet((t.nanoTime() - start) / 1_000_000)
                t.depth.decrementAndGet()
            }
        }

        
        suspend fun <T> settle(block: suspend () -> T): T = measure(Part.Settle, block)

        
        suspend fun <T> typing(block: suspend () -> T): T = measure(Part.Type, block)
    }
}
