package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.engine.model.takeWhole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

sealed interface GrantResult {
    data object Granted : GrantResult
    data object HelperUnavailable : GrantResult
    data class Refused(val output: String) : GrantResult
    data object TimedOut : GrantResult
}

/** Turns on notification access with one shell command, so that the user does not have to look for it in the settings. */
object ListenerGrant {
    const val EXEC_TIMEOUT_MS = 10_000L
    const val WAIT_MS = 2_000L
    const val POLL_MS = 200L
    const val OUTPUT_LOG_LIMIT = 120

    fun command(packageName: String, className: String): String {
        require(validPackage(packageName)) { "bad package name" }
        require(validClass(className)) { "bad class name" }
        return "cmd notification allow_listener '$packageName/$className'"
    }

    private val PACKAGE = Regex("(?!\\.)[A-Za-z0-9_.]{1,255}(?<!\\.)")
    private val CLASS = Regex("(?!\\.)[A-Za-z0-9_.$]{1,255}(?<!\\.)")

    fun validPackage(s: String): Boolean = PACKAGE.matches(s)

    fun validClass(s: String): Boolean = CLASS.matches(s)

    /**
     * [ensureEnabled] comes before the command: Android refuses access for a service that is switched off. Whether it worked is what Android
     * says afterwards ([authorized]), never what the command printed. [exec] returns null when the helper is not there.
     */
    suspend fun run(
        command: String, exec: suspend (String) -> String?, authorized: () -> Boolean, ensureEnabled: () -> Unit, onGranted: () -> Unit,
    ): GrantResult {
        if (!authorized()) {
            ensureEnabled()
            val answer = try {
                withTimeoutOrNull(EXEC_TIMEOUT_MS) { Answer(exec(command)) }
            } catch (_: CancellationException) {
                // The helper went away. When this call itself was cancelled, that is passed on.
                currentCoroutineContext().ensureActive()
                return GrantResult.HelperUnavailable
            } catch (_: Exception) {
                return GrantResult.HelperUnavailable
            } ?: return GrantResult.TimedOut
            val output = answer.output ?: return GrantResult.HelperUnavailable
            if (!becomes(authorized)) return GrantResult.Refused(shorten(output))
        }
        onGranted()
        return GrantResult.Granted
    }

    private class Answer(val output: String?)

    private suspend fun becomes(authorized: () -> Boolean): Boolean {
        repeat((WAIT_MS / POLL_MS).toInt()) {
            if (authorized()) return true
            delay(POLL_MS)
        }
        return authorized()
    }

    private val SPACES = Regex("\\s+")

    fun shorten(output: String): String {
        val line = output.trim().replace(SPACES, " ")
        return if (line.length > OUTPUT_LOG_LIMIT) line.takeWhole(OUTPUT_LOG_LIMIT) + "…" else line
    }
}
