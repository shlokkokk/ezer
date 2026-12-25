package com.shlok.ezer.core.engine.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** The browser came back, but the service took too long for the rest. */
internal class FinishTooSlow(ms: Long) : IOException("no answer in ${ms / 1_000} s")

/**
 * A sign-in on a web page: [begin] opens it, the browser comes back to this phone, and [finish] makes the result out of that. The browser
 * waits as long and then shows [page] with the error, or null. Null when nobody comes back in time.
 */
internal suspend fun <A, T : Any, E : Exception> signInWithBrowser(
    timeoutMs: Long, finishTimeoutMs: Long, begin: (LoopbackCallback) -> A, accept: (Map<String, String>, A) -> Boolean, finish: suspend (Map<String, String>, A) -> T,
    failure: (Exception) -> E, page: (E?) -> String,
): T? {
    val callback = try { withContext(Dispatchers.IO) { LoopbackCallback.open() } } catch (e: IOException) { throw failure(e) }
    return callback.use {
        val attempt = begin(callback)
        var result: Result<T>? = null
        callback.await(timeoutMs, { accept(it, attempt) }) { params ->
            val done: Result<T> = try {
                withTimeoutOrNull(finishTimeoutMs) { Result.success(finish(params, attempt)) } ?: Result.failure(failure(FinishTooSlow(finishTimeoutMs)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(failure(e))
            }
            result = done
            @Suppress("UNCHECKED_CAST")
            page(done.exceptionOrNull() as E?)
        }
        result?.getOrThrow()
    }
}
