package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbConnectionException
import com.shlok.ezer.core.device.shell.AutoOnBlock
import com.shlok.ezer.core.device.shell.AutoOnGate
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.SuAnswer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How one start ended. */
internal sealed interface StartEnd {
    data object Arrived : StartEnd
    data object NoRoute : StartEnd

    /** [againInMs] is set when only a waiting time stands in the way. */
    data class Stopped(val status: BuiltinShellStatus, val againInMs: Long? = null) : StartEnd {
        constructor(failure: BuiltinShellFailure) : this(BuiltinShellStatus.Failed(failure))
    }
}

/** One start: tries each open route once, in order, and never throws anything but a real cancel. */
internal class HelperStarter(
    private val phone: ShellPhone,
    private val helper: StateFlow<Any?>,
    private val io: CoroutineDispatcher,
    private val autoOn: WirelessAutoOn?,
    private val handoffTimeoutMs: Long,
    private val note: (Throwable) -> Unit,
) {
    suspend fun run(): StartEnd {
        var end: StartEnd = StartEnd.NoRoute
        for (route in phone.routes()) {
            if (helper.value != null) return StartEnd.Arrived
            end = take(route)
            if (end == StartEnd.Arrived) return end
        }
        return end
    }

    private suspend fun take(route: HelperRoute): StartEnd = try {
        when (route) {
            HelperRoute.Shizuku -> shizuku()
            HelperRoute.Root -> root()
            HelperRoute.LocalPort -> localPort()
            HelperRoute.Wireless -> wireless()
        }
    } catch (e: Exception) {
        passOnCancel(e)
        note(e)
        StartEnd.Stopped(BuiltinShellFailure.Unknown)
    }

    private suspend fun shizuku(): StartEnd {
        val refused = try {
            withContext(io) { phone.platform.launchHelperViaShizuku() }
        } catch (e: Exception) {
            passOnCancel(e)
            note(e)
            BuiltinShellFailure.ShizukuBindFailed
        }
        if (refused != null) return StartEnd.Stopped(refused)
        val end = arrivedOr(BuiltinShellFailure.ShizukuBindFailed)
        if (end !is StartEnd.Stopped) return end
        // A late service must not come up beside the next route.
        withContext(io) { phone.tell { stopHelper() } }
        return end
    }

    private suspend fun root(): StartEnd {
        val answer = withContext(io) {
            phone.platform.launchHelperAsRoot().also { if (it != null) phone.tell { setRootAnswer(it) } }
        }
        return when (answer) {
            SuAnswer.Granted -> arrivedOr(BuiltinShellFailure.HelperStartFailed)
            SuAnswer.Denied -> StartEnd.Stopped(BuiltinShellFailure.RootDenied)
            SuAnswer.NoAnswer -> StartEnd.Stopped(BuiltinShellFailure.RootNoAnswer)
            SuAnswer.WrongUid -> StartEnd.Stopped(BuiltinShellFailure.RootNoShellUid)
            null -> StartEnd.Stopped(BuiltinShellFailure.RootUnavailable)
        }
    }

    private suspend fun localPort(): StartEnd {
        try {
            withContext(io) { phone.platform.launchHelperViaLocalPort() }
        } catch (e: Exception) {
            passOnCancel(e)
            note(e)
            val reason = (e as? AdbConnectionException)?.reason
            if (reason == AdbConnectionException.Reason.UNAUTHORIZED) phone.tell { setLocalPortAuthorized(false) }
            // Nobody listens there any more, or not to us: only the computer can start the helper again.
            val gone = reason == AdbConnectionException.Reason.UNAUTHORIZED || reason == AdbConnectionException.Reason.CONNECT_FAILED
            return StartEnd.Stopped(if (gone) BuiltinShellFailure.UsbHelperStopped else ShellFailures.whileConnecting(e, wifi = true))
        }
        return arrivedOr(BuiltinShellFailure.HelperStartFailed)
    }

    private suspend fun wireless(): StartEnd {
        if (phone.wirelessDebugging == false) switchOn()?.let { return it }
        try {
            withContext(io) { phone.platform.launchHelper() }
        } catch (e: Exception) {
            passOnCancel(e)
            note(e)
            return StartEnd.Stopped(ShellFailures.whileConnecting(e, phone.wifi))
        }
        return arrivedOr(BuiltinShellFailure.HelperStartFailed)
    }

    /** Null when wireless debugging is on now. */
    private suspend fun switchOn(): StartEnd? {
        val auto = autoOn
        val gate = auto?.gate(phone.wifi)
        if (auto != null && gate == AutoOnGate.Act && withContext(io) { auto.turnOn() }) return null
        return when {
            phone.wirelessDebugging != false -> null
            gate is AutoOnGate.Wait -> StartEnd.Stopped(BuiltinShellStatus.WirelessDebuggingOff, gate.ms)
            auto?.blocked?.value == AutoOnBlock.NotAllowedHere -> StartEnd.Stopped(BuiltinShellFailure.WifiNotAllowed)
            else -> StartEnd.Stopped(BuiltinShellStatus.WirelessDebuggingOff)
        }
    }

    private suspend fun arrivedOr(failure: BuiltinShellFailure): StartEnd = when {
        helper.value != null -> StartEnd.Arrived
        withTimeoutOrNull(handoffTimeoutMs) { helper.first { it != null } } != null -> StartEnd.Arrived
        else -> StartEnd.Stopped(failure)
    }
}

/** A cancel of our own job goes on; a [CancellationException] that some call made up is an error like any other. */
internal suspend fun passOnCancel(e: Exception) {
    if (e is CancellationException) currentCoroutineContext().ensureActive()
}
