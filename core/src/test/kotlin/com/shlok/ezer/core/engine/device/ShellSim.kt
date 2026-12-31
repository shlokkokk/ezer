package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbConnectionException
import com.shlok.ezer.core.device.adb.AdbKeyUnreadableException
import com.shlok.ezer.core.device.adb.AdbPairingException
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellPlatform
import com.shlok.ezer.core.device.shell.RootStart
import com.shlok.ezer.core.device.shell.ShizukuPlatformState
import com.shlok.ezer.core.device.shell.SuAnswer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** What the next starts, pairings and searches of a pretended phone do. */
enum class Launch { Reports, ReportsLate, Silent, Unreachable, Refused, KeyBroken, Strange, Crashes }

/** A pretended phone in virtual time. It writes down what it was asked to do and when. */
class ShellSim(private val scope: CoroutineScope, private val now: () -> Long) : BuiltinShellPlatform {
    val helper = MutableStateFlow<Any?>(null)
    val log = ArrayList<String>()
    /** Reads that must fail, by name. */
    val broken = HashSet<String>()

    var known = false
    var wireless: Boolean? = true
    var wifi = true
    var usb = false
    var portAllowed = false
    var root = RootStart.Off
    var shizuku = ShizukuPlatformState.Unavailable
    var launch = Launch.Reports
    var suSays: SuAnswer? = SuAnswer.Granted
    var shizukuFailure: BuiltinShellFailure? = null
    var launchTakesMs = 100L
    var windows = listOf<Int>()
    var windowTakesMs = 500L
    var pairAnswers: (Int, String) -> AdbPairingException? = { _, _ -> null }
    var pairError: Exception? = null
    var allowsPort = false
    var asksRoot = false
    var portQuestionMs = 1_000L
    var wantsAuto = false
    var switchWorks = true
    var wrongCodes = 0
    /** Calls of startPairing that have not returned. */
    var pairings = 0
    var running = 0
    var mostRunning = 0

    fun note(what: String) {
        log += "$what@${now()}"
    }

    fun times(what: String): List<Long> = log.filter { it.substringBefore('@') == what }.map { it.substringAfter('@').toLong() }

    private fun check(name: String) {
        if (name in broken) throw IllegalStateException("$name is broken")
    }

    override fun paired(): Boolean { check("paired"); return known }
    override fun setPaired(paired: Boolean) { known = paired; check("setPaired") }
    override fun wirelessDebugging(): Boolean? { check("wirelessDebugging"); return wireless }
    override fun wifiConnected(): Boolean { check("wifiConnected"); return wifi }
    override fun usbStarted(): Boolean { check("usbStarted"); return usb }
    override fun setUsbStarted(on: Boolean) { usb = on; check("setUsbStarted") }
    override fun rootStart(): RootStart { check("rootStart"); return root }
    override fun setRootAnswer(answer: SuAnswer?) { root = SuProbeHelper.rootStartOf(true, true, answer); check("setRootAnswer") }
    override fun requestRootStart(): Boolean { note("askRoot"); check("requestRootStart"); return asksRoot }
    override fun shizukuState(): ShizukuPlatformState { check("shizukuState"); return shizuku }
    override fun localPortAuthorized(): Boolean { check("localPortAuthorized"); return portAllowed }
    override fun setLocalPortAuthorized(on: Boolean) { portAllowed = on; check("setLocalPortAuthorized") }

    /** The wireless switch as Ezer writes it. A Wi-Fi that is not allowed turns it off again. */
    fun turnOn(): Boolean {
        note("switch")
        wireless = switchWorks
        return true
    }

    override fun stopHelper() {
        note("stop")
        check("stopHelper")
        helper.value = null
    }

    override fun forget() {
        note("forget")
        check("forget")
        portAllowed = false
    }

    override suspend fun findPairingPorts(timeoutMs: Long): List<Int> {
        note("search")
        check("findPairingPorts")
        delay(minOf(windowTakesMs, timeoutMs))
        return windows
    }

    override fun pair(port: Int, code: String) {
        note("pair:$port:$code")
        pairError?.let { throw it }
        pairAnswers(port, code)?.let { throw it }
    }

    override suspend fun launchHelper() = start("wireless")

    override suspend fun launchHelperViaLocalPort() = start("port")

    override suspend fun launchHelperAsRoot(): SuAnswer? {
        if (suSays != SuAnswer.Granted) {
            note("root")
            delay(launchTakesMs)
            return suSays
        }
        start("root")
        return SuAnswer.Granted
    }

    override suspend fun launchHelperViaShizuku(): BuiltinShellFailure? {
        shizukuFailure?.let {
            note("shizuku")
            delay(launchTakesMs)
            return it
        }
        start("shizuku")
        return null
    }

    override suspend fun authorizeLocalPort(): Boolean {
        note("askPort")
        delay(portQuestionMs)
        check("authorizeLocalPort")
        return allowsPort
    }

    private suspend fun start(route: String) {
        note(route)
        running++
        mostRunning = maxOf(mostRunning, running)
        val how = launch
        try {
            delay(launchTakesMs)
        } finally {
            running--
        }
        when (how) {
            Launch.Reports -> reports(50)
            Launch.ReportsLate -> reports(20_000)
            Launch.Silent -> Unit
            Launch.Unreachable -> throw AdbConnectionException(AdbConnectionException.Reason.CONNECT_FAILED, "nobody there")
            Launch.Refused -> throw AdbConnectionException(AdbConnectionException.Reason.UNAUTHORIZED, "key refused")
            Launch.KeyBroken -> throw AdbKeyUnreadableException("broken key")
            Launch.Strange -> throw AdbConnectionException(AdbConnectionException.Reason.PROTOCOL, "HTTP/1.1")
            Launch.Crashes -> throw IllegalStateException("crash in $route")
        }
    }

    private fun reports(afterMs: Long) {
        scope.launch {
            delay(afterMs)
            helper.value = Any()
        }
    }
}
