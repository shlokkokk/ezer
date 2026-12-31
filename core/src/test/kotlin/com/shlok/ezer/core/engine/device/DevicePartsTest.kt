package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.SystemSkin
import com.shlok.ezer.core.device.VendorFamily
import com.shlok.ezer.core.device.access.AppAccessState
import com.shlok.ezer.core.device.adb.AdbIdentity
import com.shlok.ezer.core.device.adb.AdbKeyState
import com.shlok.ezer.core.device.adb.AdbKeyStore
import com.shlok.ezer.core.device.adb.AdbKeyUnreadableException
import com.shlok.ezer.core.device.adb.WrappedKeyFile
import com.shlok.ezer.core.engine.device.HandoffProtocol.Reject
import com.shlok.ezer.core.device.shell.NonceSlots
import com.shlok.ezer.core.device.shell.NonceStore
import com.shlok.ezer.core.selfcheck.Advice
import com.shlok.ezer.core.selfcheck.CheckOutcome
import com.shlok.ezer.core.selfcheck.CheckStatus
import com.shlok.ezer.core.selfcheck.DeviceFacts
import com.shlok.ezer.core.selfcheck.SelfCheck
import com.shlok.ezer.core.selfcheck.SelfCheckPort
import com.shlok.ezer.core.selfcheck.SelfCheckState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.KeyGenerator
import kotlin.concurrent.thread

/** The hand-off of the helper, the adb key, app access, kinds of phones and the self-check. */
@OptIn(ExperimentalCoroutinesApi::class)
class DevicePartsTest {
    @get:Rule val folder = TemporaryFolder()

    // Hand-off

    private class Slots(@Volatile var now: NonceSlots = NonceSlots()) : NonceStore {
        override fun load() = now
        override fun save(slots: NonceSlots) { now = slots }
    }

    @Test
    fun `a nonce works once, also from many threads at the same time`() {
        repeat(20) {
            val nonces = HandoffNonceManager(Slots(), { 0L })
            val launch = nonces.issueLaunch()
            val got = CopyOnWriteArrayList<String>()
            List(8) { thread { nonces.accept(launch)?.let(got::add) } }.forEach { it.join() }
            assertEquals(1, got.size)
            assertTrue(nonces.matches(got.single()))
        }
    }

    @Test
    fun `any accepted nonce ends all the others, and clearing ends everything`() {
        val store = Slots()
        val nonces = HandoffNonceManager(store, { 0L })
        val (launch, usb) = nonces.issueLaunch() to nonces.usbNonce()
        assertEquals(64, launch.length)
        val resume = nonces.accept(usb)!!
        assertEquals(listOf(false, false, true), listOf(launch, usb, resume).map(nonces::matches))
        nonces.clear()
        assertFalse(nonces.matches(resume))
        assertEquals(1, nonces.resets.value)
        for (odd in listOf(null, "", "x", launch + "0", launch.dropLast(1))) assertNull(nonces.accept(odd))
    }

    @Test
    fun `case 38 and 39 - times in the future are not valid`() {
        var boot = 50_000L
        var wall = 1_000_000_000L
        val nonces = HandoffNonceManager(Slots(), { boot }, { wall })
        val launch = nonces.issueLaunch()
        boot = 10
        assertFalse("after a restart of the phone", nonces.matches(launch))
        val usb = nonces.usbNonce()
        wall -= 1_000
        assertFalse("after the clock was set back", nonces.matches(usb))
        assertNotEquals(usb, nonces.usbNonce())
    }

    @Test
    fun `case 36 and 37 - only our own helper of this very app is taken`() {
        fun check(uid: Int = 2_000, told: Int = uid, pid: Int = 7, apk: String? = "/a.apk", binder: Boolean = true) =
            HandoffProtocol.check(uid, 7, told, pid, apk, "/a.apk", binder)
        assertNull(check())
        for (uid in listOf(0, 1_002_000, 10_123, -1, 1_000)) assertEquals(Reject.NotShell, check(uid))
        assertEquals(listOf(Reject.IdMismatch, Reject.IdMismatch, Reject.StaleApk, Reject.StaleApk, Reject.NoBinder), listOf(check(told = 0), check(pid = 8), check(apk = "/old.apk"), check(apk = null), check(binder = false)))
        val note = HandoffDiag()
        note.reject(Reject.NotShell, 1_002_000)
        assertFalse("no number", note.lastRejection!!.any(Char::isDigit))
        note.launchStarted()
        assertNull(note.lastRejection)
    }

    @Test
    fun `the USB file is written again when the helper comes or goes and after a clear`() = runTest {
        assertEquals(listOf(false, true, false), HandoffProtocol.usbScriptWrites(flowOf(null, "h", null), flowOf(0)).toList().let { listOf(it.first(), true in it, it.last()) })
    }

    @Test
    fun `case 40 - sockets with odd numbers are not web views`() {
        assertEquals(listOf(12, null, null, null), listOf("webview_devtools_remote_12", "webview_devtools_remote_012", "webview_devtools_remote_0", "chrome_devtools_remote").map(DevtoolsSocketHelper::pidOf))
    }

    // The adb key

    private val wrap = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `a key file of the old version is read by the new one and the other way round`() {
        val file = File(folder.root, "adb/adbkey.bin")
        val old = AdbIdentity.generate("ezer@phone")
        WrappedKeyFile(file) { wrap }.write(old.keyPair.private.encoded)
        val new = AdbIdentityManager(WrappedAdbKeyStore(file) { wrap }, { "ezer@phone" }).forConnect()
        assertEquals(old.adbPublicKey, new.adbPublicKey)
        assertArrayEquals(old.certificate.encoded, new.certificate.encoded)
        WrappedAdbKeyStore(file) { wrap }.write(TestTls.mine.keyPair.private.encoded)
        assertArrayEquals(TestTls.mine.keyPair.private.encoded, WrappedKeyFile(file) { wrap }.read())
        assertEquals(listOf("adbkey.bin"), file.parentFile.list()!!.toList())
        WrappedAdbKeyStore(file) { wrap }.clear()
        assertNull(WrappedAdbKeyStore(file) { wrap }.read())
    }

    @Test
    fun `a broken key file is unreadable, whatever is wrong with it`() {
        val file = File(folder.root, "k")
        val store = WrappedAdbKeyStore(file) { wrap }
        store.write(ByteArray(100))
        val good = file.readBytes()
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        for (bytes in listOf(ByteArray(0), byteArrayOf(12), byteArrayOf(0) + ByteArray(40), good.dropLast(1).toByteArray(), byteArrayOf(-1) + good, good.clone().also { it[20] = (it[20] + 1).toByte() })) {
            file.writeBytes(bytes)
            assertTrue(runCatching { store.read() }.exceptionOrNull() is AdbKeyUnreadableException)
        }
        file.writeBytes(good)
        assertTrue(runCatching { WrappedAdbKeyStore(file) { other }.read() }.exceptionOrNull() is AdbKeyUnreadableException)
        assertTrue(runCatching { WrappedAdbKeyStore(file) { throw IllegalStateException("keystore") }.read() }.exceptionOrNull() is AdbKeyUnreadableException)
        assertEquals(100, store.read()!!.size)
    }

    private class KeyBox(var key: ByteArray?, var failures: Int = 0) : AdbKeyStore {
        var writes = 0
        override fun read() = if (failures-- > 0) throw AdbKeyUnreadableException("busy") else key
        override fun write(pkcs8: ByteArray) { key = pkcs8; writes++ }
        override fun clear() { key = null }
    }

    @Test
    fun `case 27 - only a pairing replaces a key, and a short failure of the keystore costs none`() {
        val good = TestTls.mine.keyPair.private.encoded
        val none = AdbIdentityManager(KeyBox(null), { "n" }, secondLookMs = 1)
        // Without any key the phone answers "not authorized", which leads the user to a new pairing.
        assertNotNull(none.forConnect())
        assertEquals(AdbKeyState.Created, none.state)

        val short = KeyBox(good, failures = 1)
        val kept = AdbIdentityManager(short, { "n" }, secondLookMs = 1)
        assertArrayEquals(good, kept.forPairing().keyPair.private.encoded)
        assertEquals(listOf(0, AdbKeyState.Loaded, null), listOf(short.writes, kept.state, kept.problem))

        val dead = KeyBox(good, failures = 99)
        val replaced = AdbIdentityManager(dead, { "n" }, secondLookMs = 1)
        assertTrue(runCatching { replaced.forConnect() }.exceptionOrNull() is AdbKeyUnreadableException)
        assertEquals(AdbKeyState.Unreadable, replaced.state)
        assertNotNull(replaced.problem)
        assertEquals("connecting replaces nothing", 0, dead.writes)
        replaced.forPairing()
        assertEquals(1, dead.writes)

        for (junk in listOf(ByteArray(5), java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(1_024) }.generateKeyPair().private.encoded))
            assertTrue(runCatching { AdbIdentityManager(KeyBox(junk), { "n" }).forConnect() }.exceptionOrNull() is AdbKeyUnreadableException)
    }

    // App access

    @Test
    fun `an unreadable list blocks every app and says why`() {
        val broken = AppAccessState(shareAllowed = setOf("a.b"), available = false)
        for (app in listOf("a.b", "c.d", "", null)) {
            val denied = AppAccessGuard.denial(broken, app)!!
            assertEquals("app_access_unreadable", denied.code)
            assertTrue(denied.message!!.isNotBlank())
        }
        assertFalse(AppAccessGuard.canShare(broken, "a.b"))
        val state = AppAccessState(setOf("bank"), setOf("bank"))
        assertEquals(listOf("app_blocked", null, "app_access_unverified"), listOf("bank", "x", null).map { AppAccessGuard.denial(state, it)?.code })
        assertNull("nothing is blocked, so nothing has to be known", AppAccessGuard.denial(AppAccessState(), null))
    }

    // Phones

    @Test
    fun `case 46 and 47 and the plain phones`() {
        fun of(maker: String, brand: String, product: String, display: String = "", build: String = "", vararg props: Pair<String, String>) =
            PhoneIdentityResolver.resolve(maker, brand, product, display, build, props.toMap()::get).run { listOf(family, skin, skinMajor) }
        assertEquals(listOf(VendorFamily.Google, null, null), of("Xiaomi", "Xiaomi", "sdk_gphone64_arm64"))
        assertEquals(listOf(VendorFamily.Xiaomi, SystemSkin.MIUI, 14), of("unknown", "Redmi", "x", "", "V14.0.5", "ro.miui.ui.version.name" to "V140"))
        assertEquals(listOf(VendorFamily.Xiaomi, SystemSkin.HyperOS, 2), of("Xiaomi", "POCO", "x", "", "", "ro.mi.os.version.name" to "OS2.0"))
        assertEquals(listOf(VendorFamily.Samsung, SystemSkin.OneUI, 6), of("samsung", "samsung", "x", "", "", "ro.build.version.oneui" to "60101"))
        assertEquals(listOf(VendorFamily.Oplus, SystemSkin.OxygenOS, 13), of("OnePlus", "OnePlus", "x", "", "", "ro.oxygen.version" to "13.1"))
        assertEquals(listOf(VendorFamily.Vivo, SystemSkin.OriginOS, 2), of("vivo", "iQOO", "x", "OriginOS Ocean"))
        assertEquals(listOf(VendorFamily.Huawei, SystemSkin.EMUI, 11), of("HUAWEI", "HUAWEI", "x", "", "", "ro.build.version.emui" to "EmotionUI_11.0.0"))
        assertEquals(listOf(VendorFamily.Generic, null, null), of("Nokia", "Nokia", "x"))
    }

    // Self-check

    private class Checks(private val act: suspend Checks.(SelfCheck) -> CheckOutcome = { CheckOutcome.pass("ok") }) : SelfCheckPort {
        val ran = Collections.synchronizedList(ArrayList<SelfCheck>())
        var released = 0
        var onRelease: suspend () -> Unit = {}
        override suspend fun facts(): DeviceFacts = throw IllegalStateException("no facts")
        override suspend fun check(check: SelfCheck): CheckOutcome { ran += check; return act(check) }
        override suspend fun release() { released++; onRelease() }
    }

    private fun TestScope.checker(port: SelfCheckPort, budget: Long = 90_000) = SelfCheckEngine(port, { currentTime }, budget)

    @Test
    fun `case 48 and 50 - a step with limits blocks nothing, and a failed one blocks those that need it`() = runTest {
        for (bad in SelfCheck.entries) for (partial in listOf(true, false)) {
            val port = Checks { if (it != bad) CheckOutcome.pass("ok") else if (partial) CheckOutcome.partial("half", Advice.Error) else CheckOutcome.fail("no", Advice.Error) }
            val end = checker(port).run()
            val stopped = end.results.filter { it.status == CheckStatus.Skipped }.map { it.check }
            assertEquals("$bad", if (partial) emptyList() else SelfCheck.entries.filter { c -> c != bad && generateSequence(setOf(c)) { s -> s.flatMap { it.needs }.toSet().ifEmpty { null } }.any { bad in it } }, stopped)
            assertEquals(listOf(SelfCheckState.Phase.Done, 1), listOf(end.phase, port.released))
            assertTrue("Device: unknown" in SelfCheckReportRenderer.render(end))
        }
        assertEquals("[Compatibility]", SelfCheckReportRenderer.issueTitle(null))
    }

    @Test
    fun `case 49 - the last step gets what is left, the rest is out of time`() = runTest {
        val port = Checks { delay(3_600_000); CheckOutcome.pass("never") }
        val end = checker(port, budget = 4_000).run()
        assertTrue("$currentTime", currentTime <= 4_000)
        assertEquals(CheckStatus.Fail, end.of(port.ran.last()).status)
        assertEquals(Advice.TimedOut, end.of(port.ran.last()).advice)
        assertEquals(1, port.released)
    }

    @Test
    fun `a crash in a check hides its message, and one in the release changes nothing`() = runTest {
        val port = Checks { throw IllegalArgumentException("token=abcdef123456") }.apply { onRelease = { throw IllegalStateException() } }
        val end = checker(port).run()
        assertEquals(SelfCheckState.Phase.Done, end.phase)
        assertFalse("abcdef" in SelfCheckReportRenderer.render(end))
        assertTrue("IllegalArgumentException" in SelfCheckReportRenderer.render(end))
    }

    @Test
    fun `a cancel at any moment still releases, and two runs do not mix`() {
        for (at in listOf(0L, 1L, 150L, 950L)) runTest {
            val port = Checks { delay(100); CheckOutcome.pass("ok") }.apply { onRelease = { delay(20) } }
            val checker = checker(port)
            val job = launch { checker.run() }
            advanceTimeBy(at + 1)
            job.cancelAndJoin()
            assertEquals(1, port.released)
            assertEquals(SelfCheckState.Phase.Cancelled, checker.state.value.phase)
            assertTrue(checker.state.value.results.all { it.status.final })
        }
        runTest {
            val port = Checks { delay(10); CheckOutcome.pass("ok") }
            val checker = checker(port)
            List(2) { async { checker.run() } }.forEach { assertEquals(SelfCheckState.Phase.Done, it.await().phase) }
            assertEquals(SelfCheck.entries + SelfCheck.entries, port.ran.toList())
            assertEquals(2, port.released)
        }
    }

    @Test
    fun `a release that hangs does not hold the next run`() = runTest {
        val port = Checks().apply { onRelease = { delay(3_600_000) } }
        checker(port).run()
        assertTrue("$currentTime", currentTime < 60_000)
    }

    @Test
    fun `a check that ignores the cancel cannot stop the release`() = runTest {
        val port = Checks { withContext(NonCancellable) { delay(500) }; CheckOutcome.pass("ok") }
        val job = launch { checker(port).run() }
        advanceTimeBy(100)
        job.cancelAndJoin()
        assertEquals(1, port.released)
    }

    @Test
    fun `the end of a text is cut without half a secret and without half an emoji`() {
        assertEquals("\u2026bbbbb", SelfCheckReportRenderer.tail("aaaaa\uD83D\uDE00bbbbb", 6))
        assertNull(SelfCheckReportRenderer.tail("  \n "))
        assertNull(SelfCheckReportRenderer.tail(null))
        val long = "Bearer " + "abcdefghij".repeat(40)
        assertFalse("abcdefghij" in SelfCheckReportRenderer.tail(long)!!)
    }
}
