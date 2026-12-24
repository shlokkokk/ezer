package com.shlok.ezer.core.model.usage

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.run.record.RunEvent
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * What one task used, with its helpers, backup models and retries.
 *
 * [limit] is what its owner allows. It is looked at before each call, because nobody knows before how long an answer gets: a task
 * can end a little above it, by one call.
 */
class RunUsageTally(val cost: RunCost? = null, val limit: Long? = null) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RunUsageTally>

    private val logicalCalls = AtomicInteger()
    private val calls = AtomicInteger()
    private val unreported = AtomicInteger()
    private val httpUnreported = AtomicInteger()
    private val input = AtomicLong()
    private val output = AtomicLong()
    private val cached = AtomicLong()
    private val guessed = AtomicLong()

    /** Reported tokens, and a guess for calls whose provider does not report any. */
    val spent: Long get() = input.get() + output.get() + guessed.get()

    fun check() {
        val most = limit ?: return
        if (spent >= most) throw ModelError.TaskLimitReached(most, spent)
    }

    /** For a call that was paid but came without numbers. */
    fun guess(tokens: Int) { guessed.addAndGet(tokens.coerceAtLeast(0).toLong()) }

    
    fun add(usage: Usage?, httpAttempts: Int) {
        logicalCalls.incrementAndGet()
        if (usage == null) unreported.incrementAndGet()
        val attempts = httpAttempts.coerceAtLeast(0)
        calls.addAndGet(attempts)
        httpUnreported.addAndGet((attempts - if (usage == null) 0 else 1).coerceAtLeast(0))
        if (usage == null) return
        input.addAndGet(usage.inputTokens.toLong())
        output.addAndGet(usage.outputTokens.toLong())
        cached.addAndGet(usage.cachedInputTokens.toLong())
    }

    
    fun event(atMs: Long, cost: TaskCost? = null) = RunEvent.ModelCalls(
        atMs, logicalCalls.get(), unreported.get(), input.get(), output.get(), cached.get(), calls.get(), httpUnreported.get(), cost = cost,
    )
}
