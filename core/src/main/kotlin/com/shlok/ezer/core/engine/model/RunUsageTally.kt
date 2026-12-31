package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.usage.TaskCost
import com.shlok.ezer.core.run.record.RunEvent
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Counts all model calls of one task, wherever they come from, and stops the task at [limit] tokens. */
class RunUsageTally(val cost: RunCost? = null, val limit: Long? = null) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RunUsageTally>

    private var calls = 0
    private var silent = 0
    private var requests = 0
    private var silentRequests = 0
    private var input = 0L
    private var output = 0L
    private var cached = 0L
    private var guessed = 0L

    /** Reported and guessed tokens. */
    val spent: Long get() = synchronized(this) { input + output + guessed }

    fun check() {
        val now = spent
        if (limit != null && now >= limit) throw ModelError.TaskLimitReached(limit, now)
    }

    /** Tokens of a call that was paid but not reported. Only the limit knows them. */
    fun guess(tokens: Int) = synchronized(this) { guessed += tokens.coerceAtLeast(0) }

    fun add(usage: Usage?, httpAttempts: Int) = synchronized(this) {
        calls++
        requests += httpAttempts
        silentRequests += if (usage == null) httpAttempts else httpAttempts - 1
        if (usage == null) silent++
        input += usage?.inputTokens ?: 0
        output += usage?.outputTokens ?: 0
        cached += usage?.cachedInputTokens ?: 0
    }

    fun event(atMs: Long, cost: TaskCost? = null): RunEvent.ModelCalls = synchronized(this) {
        RunEvent.ModelCalls(atMs, calls, silent, input, output, cached, requests, silentRequests, cost)
    }
}
