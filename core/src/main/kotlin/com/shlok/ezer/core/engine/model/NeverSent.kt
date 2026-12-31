package com.shlok.ezer.core.engine.model

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** True only when it is certain that the service saw nothing of the request, so that no order can exist. */
internal fun neverSent(error: Throwable): Boolean = generateSequence(error) { it.cause }.take(MAX_CAUSES).any { cause ->
    cause is UnknownHostException || cause is ConnectException || cause is NoRouteToHostException || cause is SSLHandshakeException || cause is SSLPeerUnverifiedException ||
        (cause is SocketTimeoutException && cause.message.orEmpty().contains("connect", ignoreCase = true))
}

private const val MAX_CAUSES = 6
