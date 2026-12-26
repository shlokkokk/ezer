package com.shlok.ezer.core.engine.proactive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

sealed interface GrantResult {
    data object Granted : GrantResult
    data object HelperUnavailable : GrantResult
    data class Refused(val output: String) : GrantResult
    data object TimedOut : GrantResult
}

object ListenerGrant {
    const val EXEC_TIMEOUT_MS = 10_000L
    const val WAIT_MS = 2_000L
    const val POLL_MS = 200L
    const val OUTPUT_LOG_LIMIT = 400

    private val PACKAGE_RE = Regex("^[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*$")
    private val CLASS_RE = Regex("^[A-Za-z0-9_$]+(?:\\.[A-Za-z0-9_$]+)*$")

    fun validPackage(s: String): Boolean =
        s.length in 1..255 && !s.startsWith('.') && !s.endsWith('.') && PACKAGE_RE.matches(s)

    fun validClass(s: String): Boolean =
        s.length in 1..255 && !s.startsWith('.') && !s.endsWith('.') && CLASS_RE.matches(s)

    fun command(packageName: String, className: String): String {
        require(validPackage(packageName)) { "invalid package: $packageName" }
        require(validClass(className)) { "invalid class: $className" }
        return "cmd notification allow_listener '$packageName/$className'"
    }

    suspend fun run(
        command: String,
        exec: suspend (String) -> String?,
        authorized: () -> Boolean,
        ensureEnabled: () -> Unit,
        onGranted: () -> Unit,
    ): GrantResult {
        val output = try {
            withTimeout(EXEC_TIMEOUT_MS) {
                exec(command)
            } ?: return GrantResult.HelperUnavailable
        } catch (_: TimeoutCancellationException) {
            return GrantResult.TimedOut
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            return GrantResult.HelperUnavailable
        } catch (_: Exception) {
            return GrantResult.HelperUnavailable
        }

        if (output.isBlank().not() && !authorized()) {
            val waited = pollAuthorized(authorized)
            if (!waited) return GrantResult.Refused(shorten(output))
        } else if (!authorized()) {
            val waited = pollAuthorized(authorized)
            if (!waited) return GrantResult.TimedOut
        }

        ensureEnabled()
        onGranted()
        return GrantResult.Granted
    }

    private suspend fun pollAuthorized(authorized: () -> Boolean): Boolean {
        var elapsed = 0L
        while (elapsed < WAIT_MS) {
            if (authorized()) return true
            delay(POLL_MS)
            elapsed += POLL_MS
        }
        return authorized()
    }

    fun shorten(output: String): String {
        val trimmed = output.trim()
        return NoticeFilter.cap(trimmed, OUTPUT_LOG_LIMIT)
    }
}
