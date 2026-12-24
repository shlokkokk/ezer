package com.shlok.ezer.core.model.oauth

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext

/**
 * Runs [block] to its end even when the caller is cancelled, while the caller itself stops waiting at once.
 * A refresh token often works only once: stopping a task between the server's answer and saving it would lose the
 * new token, and the user would have to sign in again.
 */
suspend fun <T> finishRefresh(block: suspend () -> T): T =
    CoroutineScope(currentCoroutineContext().minusKey(Job)).async { runCatching { block() } }.await().getOrThrow()
