package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.net.ProxyFailure

/** Which errors pass by themselves. */
object ModelErrors {
    /** The same model may be asked again after a while. */
    fun transient(e: Throwable): Boolean = when (e) {
        is ModelError.RateLimited, is ModelError.Network -> true
        is ModelError.Proxy -> e.failure == ProxyFailure.Unreachable
        is ModelError.Server -> e.status in 500..599
        else -> streamFault(e)
    }

    /** One broken stream says nothing about the next. A whole answer that makes no sense stays that way. */
    fun streamFault(e: Throwable): Boolean = e is ModelError.StreamCut || (e is ModelError.BadResponse && e.inStream)
}
