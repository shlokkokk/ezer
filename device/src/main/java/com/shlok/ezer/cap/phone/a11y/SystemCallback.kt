package com.shlok.ezer.cap.phone.a11y

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal suspend fun <T> awaitSystemCallback(timeoutMs: Long, start: (complete: (T) -> Boolean) -> Unit): T? =
    withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            start { value ->
                if (cont.isActive) {
                    cont.resume(value)
                    true
                } else {
                    false
                }
            }
        }
    }

internal const val SYSTEM_CALLBACK_GRACE_MS = 5_000L

internal fun gestureResultWaitMs(strokes: List<Pair<Long, Long>>): Long =
    (strokes.maxOfOrNull { (startAt, duration) -> startAt + duration } ?: 0L) + SYSTEM_CALLBACK_GRACE_MS
