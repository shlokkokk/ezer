package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbConnectionException
import com.shlok.ezer.core.device.adb.AdbKeyUnreadableException
import com.shlok.ezer.core.device.adb.AdbPairingException
import com.shlok.ezer.core.device.shell.Backoff
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellFailure.AuthorizationRevoked
import com.shlok.ezer.core.device.shell.BuiltinShellFailure.ConnectFailed
import com.shlok.ezer.core.device.shell.BuiltinShellFailure.HelperStartFailed
import com.shlok.ezer.core.device.shell.BuiltinShellFailure.KeyUnreadable
import com.shlok.ezer.core.device.shell.BuiltinShellFailure.NoWifi
import com.shlok.ezer.core.device.shell.BuiltinShellFailure.NotLocal
import com.shlok.ezer.core.device.shell.BuiltinShellFailure.PairingWindowClosed
import com.shlok.ezer.core.device.shell.BuiltinShellFailure.ShizukuBindFailed
import com.shlok.ezer.core.device.shell.BuiltinShellFailure.Unknown
import com.shlok.ezer.core.device.shell.BuiltinShellFailure.WrongCode
import java.io.IOException

/** What an error means for the user, and which failures time alone may heal. */
internal object ShellFailures {
    private const val MAX_MESSAGE = 200
    private val healsWithTime = setOf(ConnectFailed, HelperStartFailed, ShizukuBindFailed, Unknown)

    fun retryable(failure: BuiltinShellFailure): Boolean = failure in healsWithTime

    fun whileConnecting(error: Throwable, wifi: Boolean): BuiltinShellFailure = when (error) {
        is AdbKeyUnreadableException -> KeyUnreadable
        is AdbConnectionException -> when (error.reason) {
            AdbConnectionException.Reason.UNAUTHORIZED -> AuthorizationRevoked
            AdbConnectionException.Reason.NOT_LOCAL -> NotLocal
            else -> if (wifi) ConnectFailed else NoWifi
        }
        else -> Unknown
    }

    fun whilePairing(error: Throwable): BuiltinShellFailure = when (error) {
        is AdbKeyUnreadableException -> KeyUnreadable
        is AdbPairingException -> when (error.reason) {
            AdbPairingException.Reason.WRONG_CODE -> WrongCode
            AdbPairingException.Reason.NOT_LOCAL -> NotLocal
            AdbPairingException.Reason.CONNECT_FAILED -> PairingWindowClosed
            else -> Unknown
        }
        is IOException -> PairingWindowClosed
        else -> Unknown
    }

    /** One line for the diagnostics page. */
    fun line(error: Throwable): String {
        val reason = when (error) {
            is AdbConnectionException -> error.reason.name
            is AdbPairingException -> error.reason.name
            else -> null
        }
        val message = error.message.orEmpty().split(LINE_BREAKS).joinToString(" ") { it.trim() }.trim().take(MAX_MESSAGE)
        return buildString {
            append(error.javaClass.simpleName)
            if (reason != null) append('(').append(reason).append(')')
            if (message.isNotEmpty()) append(": ").append(message)
        }
    }

    private val LINE_BREAKS = Regex("[\\r\\n]+")
}

/** Doubling wait after each failure in a row, null once the limit is reached. */
object BackoffDelay {
    fun delayAfter(backoff: Backoff, failures: Int): Long? {
        if (failures >= backoff.maxAttempts) return null
        var wait = backoff.baseMs
        repeat((failures - 1).coerceAtLeast(0)) { if (wait < backoff.maxMs) wait *= 2 }
        return minOf(wait, backoff.maxMs)
    }
}
