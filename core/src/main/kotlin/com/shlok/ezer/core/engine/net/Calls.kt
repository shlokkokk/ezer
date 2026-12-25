package com.shlok.ezer.core.engine.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/**
 * Sends the call and gives what [read] makes of the answer. [read] runs on a thread of the HTTP client.
 * [timeoutSec] is the time for all of it: waiting in line, name lookup, redirects and [read].
 */
internal suspend fun <T> Call.awaitBody(timeoutSec: Int? = null, read: (Response) -> T): T {
    if (timeoutSec == null || timeoutSec <= 0) return answer(read)
    timeout().timeout(timeoutSec.toLong(), TimeUnit.SECONDS)
    // The client counts only from the moment it sends. A real clock, also when the caller runs on a test dispatcher with its own time.
    val done = withContext(Dispatchers.Default) {
        withTimeoutOrNull(timeoutSec * 1_000L) { Box(answer(read)) }
    }
    return (done ?: throw InterruptedIOException("timeout")).value
}

private class Box<T>(val value: T)

private suspend fun <T> Call.answer(read: (Response) -> T): T = suspendCancellableCoroutine { waiting ->
    waiting.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)

        override fun onResponse(call: Call, response: Response) {
            // Every throwable has to reach the caller, or it waits for ever.
            waiting.resumeWith(runCatching { response.use(read) })
        }
    })
}
