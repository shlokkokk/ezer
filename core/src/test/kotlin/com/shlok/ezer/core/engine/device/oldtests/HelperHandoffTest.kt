package com.shlok.ezer.core.engine.device.oldtests

import com.shlok.ezer.core.device.*
import com.shlok.ezer.core.device.access.*
import com.shlok.ezer.core.device.adb.*
import com.shlok.ezer.core.device.shell.*
import com.shlok.ezer.core.engine.device.*
import com.shlok.ezer.core.engine.device.HandoffProtocol.Reject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

class HelperHandoffTest {
    private class MemStore : NonceStore {
        var slots = NonceSlots()
        override fun load() = slots
        override fun save(slots: NonceSlots) { this.slots = slots }
    }

    private var now = 1_000L
    private var wall = 1_700_000_000_000L

    private fun nonces(store: NonceStore = MemStore()): HandoffNonceManager {
        var n = 0
        return HandoffNonceManager(store, clock = { now }, wallClock = { wall }) { "n${++n}" }
    }

    @Test
    fun onlyARootHelperIsDroppedToShell() {
        assertTrue(HandoffProtocol.mustDropRoot(0))
        assertFalse(HandoffProtocol.mustDropRoot(HandoffProtocol.SHELL_UID))
        assertFalse(HandoffProtocol.mustDropRoot(10_123))
    }

    @Test
    fun relaunchedHelperRunsTheSameEntryWithTheSameArgumentsAsTheShellCommand() {
        val args = HandoffProtocol.helperArgs("com.example.app", 10_123, "ab,cd")
        assertEquals(
            listOf("setsid", "app_process", "/system/bin", "--nice-name=com.example.app:helper", HandoffProtocol.HELPER_CLASS, "com.example.app", "10123", "ab,cd"),
            args,
        )
        val viaAdbd = HandoffProtocol.command("/data/app/base.apk", "com.example.app", 10_123, "ab,cd")
        assertTrue(viaAdbd.contains("${HandoffProtocol.HELPER_CLASS} 'com.example.app' 10123 'ab,cd'"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun usbScriptIsRewrittenWithAFreshNonceWhenNoncesAreClearedWhileNoHelperIsConnected() = runTest {
        var n = 0
        val gate = HandoffNonceManager(MemStore(), clock = { now }, wallClock = { wall }) { "f00d%04d".format(++n) }
        val helper = MutableStateFlow<Any?>(null)
        val written = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            HandoffProtocol.usbScriptWrites(helper, gate.resets).collect { connected ->
                written += HandoffProtocol.usbFile(connected, "/a.apk", "p", 1, { "pin" }, gate::usbNonce, "/s.sh")
            }
        }
        assertEquals(1, written.size)
        val stale = gate.usbNonce()
        assertTrue(written[0].contains(stale))
        gate.clear()
        assertEquals(2, written.size)
        assertFalse(written[1].contains(stale))
        assertFalse(gate.matches(stale))
        assertTrue(gate.matches(gate.usbNonce()))
        assertTrue(written[1].contains(gate.usbNonce()))
    }

    @Test
    fun onlyShellWithMatchingIdsAndCurrentApkPasses() {
        fun check(uid: Int = 2000, pid: Int = 77, rUid: Int = uid, rPid: Int = pid, apk: String? = "/a.apk", binder: Boolean = true) =
            HandoffProtocol.check(uid, pid, rUid, rPid, apk, "/a.apk", binder)
        assertNull(check())
        assertEquals(Reject.NotShell, check(uid = 10123))
        assertEquals(Reject.NotShell, check(uid = 0))
        assertEquals(Reject.IdMismatch, check(rPid = 78))
        assertEquals(Reject.IdMismatch, check(rUid = 0))
        assertEquals(Reject.StaleApk, check(apk = "/old.apk"))
        assertEquals(Reject.StaleApk, check(apk = null))
        assertEquals(Reject.NoBinder, check(binder = false))
    }

    @Test
    fun rejectionDiagnosticsAreScopedAndClassifyTheCallerWithoutNumericUids() {
        val diagnostics = HandoffDiag()
        diagnostics.reject(Reject.NotShell, callingUid = 0)
        assertEquals("NotShell(caller=Root)", diagnostics.lastRejection)

        diagnostics.launchStarted()
        assertNull(diagnostics.lastRejection)
        diagnostics.reject(Reject.NotShell, callingUid = 102_000)
        assertEquals("NotShell(caller=ShellOtherUser)", diagnostics.lastRejection)
        diagnostics.reject(Reject.NotShell, callingUid = 10_123)
        assertEquals("NotShell(caller=OrdinaryApp)", diagnostics.lastRejection)
        assertFalse(diagnostics.lastRejection!!.contains("10123"))
        diagnostics.reject(Reject.NotShell, callingUid = 1_000)
        assertEquals("NotShell(caller=Other)", diagnostics.lastRejection)
        diagnostics.reject(Reject.StaleApk, callingUid = 0)
        assertEquals("StaleApk", diagnostics.lastRejection)

        diagnostics.clear()
        assertNull(diagnostics.lastRejection)
        assertEquals(HandoffProtocol.CallerClass.Shell, HandoffProtocol.callerClass(2_000))
    }

    @Test
    fun launchNonceIsSingleUseAndRotates() {
        val g = nonces()
        val launch = g.issueLaunch()
        assertFalse(g.matches("nope"))
        assertFalse(g.matches(null))
        assertTrue(g.matches(launch))
        val next = g.accept(launch)
        assertNotNull(next)
        assertNotEquals(launch, next)
        assertNull(g.accept(launch))
        val after = g.accept(next)
        assertNotNull(after)
        assertNull(g.accept(next))
    }

    @Test
    fun acceptingEitherSlotVoidsTheOther() {
        val g = nonces()
        val resume = g.accept(g.issueLaunch())!!
        val launch = g.issueLaunch()
        assertNotNull(g.accept(resume))
        assertNull(g.accept(launch))

        val resume2 = g.accept(g.issueLaunch())!!
        val launch2 = g.issueLaunch()
        assertNotNull(g.accept(launch2))
        assertNull(g.accept(resume2))
    }

    @Test
    fun resumeNonceSurvivesProcessRestart() {
        val store = MemStore()
        val resume = nonces(store).accept(nonces(store).issueLaunch())
        assertNotNull(nonces(store).accept(resume))
    }

    @Test
    fun clearVoidsEverything() {
        val g = nonces()
        val launch = g.issueLaunch()
        g.clear()
        assertNull(g.accept(launch))
    }

    @Test
    fun randomNoncesAreLongAndDistinct() {
        val a = HandoffNonceManager.randomHexNonce()
        assertEquals(64, a.length)
        assertNotEquals(a, HandoffNonceManager.randomHexNonce())
    }

    @Test
    fun unusedLaunchNonceExpires() {
        val g = nonces()
        val launch = g.issueLaunch()
        now += HandoffNonceManager.LAUNCH_TTL_MS
        assertTrue(g.matches(launch))
        now += 1
        assertFalse(g.matches(launch))
        assertNull(g.accept(launch))
    }

    @Test
    fun launchNonceFromTheFutureIsNotTrusted() {
        val store = MemStore()
        val launch = nonces(store).issueLaunch()
        now -= 1
        assertFalse(nonces(store).matches(launch))
    }

    @Test
    fun resumeNonceDoesNotExpire() {
        val g = nonces()
        val resume = g.accept(g.issueLaunch())
        now += 10 * HandoffNonceManager.LAUNCH_TTL_MS
        assertNotNull(g.accept(resume))
    }

    @Test
    fun commandRunsHelperDetachedAndFeedsNonceThroughStdin() {
        val cmd = HandoffProtocol.command("/data/app/~~x/com.shlok.ezer-y/base.apk", "com.shlok.ezer", 10234, "ab'cd")
        assertEquals(
            "read n; (echo \"\$n\" | CLASSPATH='/data/app/~~x/com.shlok.ezer-y/base.apk' setsid app_process /system/bin " +
                "--nice-name='com.shlok.ezer:helper' com.shlok.ezer.shell.HelperMain " +
                "'com.shlok.ezer' 10234 'ab'\\''cd' >/dev/null 2>&1 &); read _",
            cmd,
        )
        assertEquals("com.shlok.ezer.helper", HandoffProtocol.authority("com.shlok.ezer"))
    }

    @Test
    fun nonceGoesOnItsOwnLine() {
        assertEquals("abc\n", String(HandoffProtocol.stdinLine("abc"), Charsets.UTF_8))
    }

    @Test
    fun certPinIsSha256HexAndIgnoresSignerOrder() {
        val a = "abc".toByteArray()
        val b = "xyz".toByteArray()
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", HandoffProtocol.certPin(listOf(a)))
        assertEquals(HandoffProtocol.certPin(listOf(a, b)), HandoffProtocol.certPin(listOf(b, a)))
        assertNotEquals(HandoffProtocol.certPin(listOf(a)), HandoffProtocol.certPin(listOf(a, b)))
        assertNull(HandoffProtocol.certPin(emptyList()))
        assertNull(HandoffProtocol.certPin(null))
    }

    private val apk = "/data/app/~~x/com.shlok.ezer-y/base.apk"
    private val scriptPath = "/storage/emulated/0/Android/data/com.shlok.ezer/files/usb-start.sh"

    @Test
    fun usbCommandUsesTheShortSdcardPathForTheMainUser() {
        assertEquals(
            "adb tcpip 5555; sleep 3; adb wait-for-device; adb shell sh /sdcard/Android/data/com.shlok.ezer/files/usb-start.sh",
            HandoffProtocol.usbCommand(scriptPath),
        )
        assertEquals(
            "adb shell sh /storage/emulated/10/Android/data/com.shlok.ezer/files/usb-start.sh",
            HandoffProtocol.usbScriptCommand("/storage/emulated/10/Android/data/com.shlok.ezer/files/usb-start.sh"),
        )
    }

    @Test
    fun usbNonceIsReusedWhileFreshAndHandsOffOnce() {
        val g = nonces()
        val usb = g.usbNonce()
        wall += HandoffNonceManager.USB_TTL_MS / 2
        assertEquals(usb, g.usbNonce())
        assertTrue(g.matches(usb))
        assertNotNull(g.accept(usb))
        assertNull(g.accept(usb))
        assertNotEquals(usb, g.usbNonce())
    }

    @Test
    fun usbNonceRotatesWhenHalfUsedAndExpires() {
        val g = nonces()
        val usb = g.usbNonce()
        wall += HandoffNonceManager.USB_TTL_MS / 2 + 1
        val fresh = g.usbNonce()
        assertNotEquals(usb, fresh)
        assertFalse(g.matches(usb))
        wall += HandoffNonceManager.USB_TTL_MS
        assertTrue(g.matches(fresh))
        wall += 1
        assertFalse(g.matches(fresh))
        assertNull(g.accept(fresh))
    }

    @Test
    fun usbNonceFromTheFutureIsNotTrusted() {
        val g = nonces()
        val usb = g.usbNonce()
        wall -= 1
        assertFalse(g.matches(usb))
    }

    @Test
    fun usbNonceSurvivesARebootButNotAnotherHandoff() {
        val store = MemStore()
        val usb = nonces(store).usbNonce()
        now = 0
        val g = nonces(store)
        assertTrue(g.matches(usb))
        assertNotNull(g.accept(g.issueLaunch()))
        assertFalse(g.matches(usb))
        assertNull(store.slots.usb)
    }

    @Test
    fun clearVoidsTheUsbNonce() {
        val g = nonces()
        val usb = g.usbNonce()
        g.clear()
        assertFalse(g.matches(usb))
    }
}
