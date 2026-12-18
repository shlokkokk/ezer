package com.shlok.ezer.core.model

import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

internal class SingleToolCall : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SingleToolCall> {
        suspend fun active(): Boolean = currentCoroutineContext()[Key] != null
    }
}
