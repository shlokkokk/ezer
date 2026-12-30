package com.shlok.ezer.core.engine.run

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Tells a waiting tool that the user wrote something new. */
class SteerSignal internal constructor(internal val pending: StateFlow<Boolean>) : AbstractCoroutineContextElement(SteerSignal) {
    companion object Key : CoroutineContext.Key<SteerSignal>
}

/** The code of a step that was not done because the user wrote something new. */
const val SKIPPED_FOR_NEW_MESSAGE = "skipped_for_new_message"

/** What [block] gives, or null when the user writes before it is done. */
suspend fun <T : Any> waitOrSteer(block: suspend () -> T): T? {
    val written = currentCoroutineContext()[SteerSignal]?.pending ?: return block()
    if (written.value) return null
    return coroutineScope {
        val waiting = async { block() }
        val message = async { written.first { it } }
        try {
            select { waiting.onAwait { it }; message.onAwait { null } }
        } finally {
            waiting.cancel()
            message.cancel()
        }
    }
}
