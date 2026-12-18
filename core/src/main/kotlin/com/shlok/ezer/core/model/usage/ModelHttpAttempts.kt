package com.shlok.ezer.core.model.usage

import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

internal class ModelHttpAttempts(
    
    private val beforeRetry: ((started: Int) -> Unit)? = null,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ModelHttpAttempts>

    private val count = AtomicInteger()
    val started: Int get() = count.get()

    fun start() {
        count.get().let { if (it > 0) beforeRetry?.invoke(it) }
        count.incrementAndGet()
    }
}
