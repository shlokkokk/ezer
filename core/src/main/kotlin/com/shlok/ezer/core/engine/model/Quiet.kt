package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelProtocol
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.atomic.AtomicLong

/** Runs [work] for as long as it moves: null once no byte of a model came for [quietMs]. */
internal suspend fun <T : Any> untilQuiet(quietMs: Long, work: suspend () -> T): T? = coroutineScope {
    val signs = SignsOfLife(currentCoroutineContext()[RequestWatch])
    val running = async(signs) { work() }
    var before: Long
    do {
        before = signs.count
        withTimeoutOrNull(quietMs) { running.await() }?.let { return@coroutineScope it }
    } while (signs.count != before)
    running.cancel()
    null
}

/** Counts whatever happens on the line and passes it on to [outer]. */
private class SignsOfLife(private val outer: RequestWatch?) : RequestWatch() {
    private val signs = AtomicLong()
    val count: Long get() = signs.get()

    override fun sending(attempt: Int, protocol: ModelProtocol, host: String, body: JsonObject) {
        outer?.sending(attempt, protocol, host, body)
        signs.incrementAndGet()
    }
    override fun answered(status: Int) { signs.incrementAndGet(); outer?.answered(status) }
    override fun received(data: String) { signs.incrementAndGet(); outer?.received(data) }
    override fun refused(text: String) { signs.incrementAndGet(); outer?.refused(text) }
    override fun moved() { signs.incrementAndGet(); outer?.moved() }
}
