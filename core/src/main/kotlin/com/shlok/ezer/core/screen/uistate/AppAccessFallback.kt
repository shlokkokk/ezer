package com.shlok.ezer.core.screen.uistate

import com.shlok.ezer.core.device.access.AppAccessDenied

internal fun Exception.rethrowAppAccess() {
    if (this is AppAccessDenied) throw this
}

internal suspend inline fun <T> screenAttempt(body: () -> T): T? = try {
    body()
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Exception) {
    e.rethrowAppAccess()
    null
}
