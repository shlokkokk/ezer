package com.shlok.ezer.core.engine.run

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

const val SKIPPED_FOR_NEW_MESSAGE: String = "skipped_for_new_message"

class SteerSignal(
    internal val pending: StateFlow<Boolean>,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SteerSignal>
}

suspend fun <T> waitOrSteer(block: suspend () -> T): T? {
    val signal = coroutineContext[SteerSignal] ?: return block()
    if (signal.pending.value) return null
    return coroutineScope {
        val work = async { block() }
        val steer = async {
            signal.pending.first { it }
            Unit
        }
        try {
            select<T?> {
                work.onAwait { value ->
                    steer.cancel()
                    value
                }
                steer.onAwait {
                    work.cancelAndJoin()
                    null
                }
            }
        } catch (e: CancellationException) {
            work.cancel()
            steer.cancel()
            throw e
        }
    }
}
