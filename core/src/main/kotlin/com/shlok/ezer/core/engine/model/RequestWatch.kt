package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelProtocol
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Follows the requests of every model call below it: usage counting, traces, the alarm for "nothing moves".
 * All but [sending] come from a network thread.
 */
abstract class RequestWatch : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RequestWatch>

    /** Right before each HTTP request. [attempt] starts at 1 for each call of the model. May throw to forbid the request. */
    open fun sending(attempt: Int, protocol: ModelProtocol, host: String, body: JsonObject) = Unit
    open fun answered(status: Int) = Unit

    /** One event of a stream, or a whole reply. */
    open fun received(data: String) = Unit
    open fun refused(text: String) = Unit

    /** Some bytes arrived. */
    open fun moved() = Unit
}

/** In the coroutine context: the caller runs only one tool call of a reply, so the service should write only one. */
object OneToolCall : CoroutineContext.Element, CoroutineContext.Key<OneToolCall> {
    override val key: CoroutineContext.Key<*> get() = this
}
