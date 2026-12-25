package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.CredentialKind
import com.shlok.ezer.core.device.CredentialProbe
import com.shlok.ezer.core.device.DeviceAccess
import com.shlok.ezer.core.device.DeviceAccessPort
import com.shlok.ezer.core.device.DeviceAccessStore
import com.shlok.ezer.core.device.DeviceCredential
import com.shlok.ezer.core.device.DeviceState
import com.shlok.ezer.core.device.SystemSkin
import com.shlok.ezer.core.device.VendorFamily
import com.shlok.ezer.core.device.access.AppAccessState
import com.shlok.ezer.core.selfcheck.Advice
import com.shlok.ezer.core.selfcheck.CheckOutcome
import com.shlok.ezer.core.selfcheck.CheckStatus
import com.shlok.ezer.core.selfcheck.DeviceFacts
import com.shlok.ezer.core.selfcheck.SelfCheck
import com.shlok.ezer.core.selfcheck.SelfCheckPort
import com.shlok.ezer.core.selfcheck.SelfCheckState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceEngineTest {

    private class FakePort(var current: DeviceState) : DeviceAccessPort {
        val calls = ArrayList<String>()
        var wakeResult = true
        var wakeChangesInteractive: Boolean? = null
        var dismissResult = true
        var showing = false
        var revealFromLock = false
        var revealResult = false
        var revealFallbackResult = false
        var probeResult: CredentialProbe? = null
        var enterResult = true
        var refused = false
        var throwOnState = false
        var onEnter: ((DeviceCredential) -> Unit)? = null

        override suspend fun state(): DeviceState {
            if (throwOnState) throw IllegalStateException("boom")
            return current
        }

        override suspend fun wake(): Boolean {
            calls += "wake"
            wakeChangesInteractive?.let { current = current.copy(interactive = it) }
            return wakeResult
        }

        override suspend fun dismiss(): Boolean {
            calls += "dismiss"
            return dismissResult
        }

        override suspend fun revealCredentialFromLockscreen(afterWake: Boolean, authorized: () -> Boolean): Boolean {
            calls += "reveal_lock:$afterWake"
            return revealFromLock
        }

        override suspend fun revealCredential(): Boolean {
            calls += "reveal"
            return revealResult
        }

        override suspend fun revealCredentialFallback(): Boolean {
            calls += "reveal_fallback"
            return revealFallbackResult
        }

        override suspend fun credentialShowing(): Boolean {
            calls += "showing"
            return showing
        }

        override suspend fun probeCredential(kind: CredentialKind): CredentialProbe? {
            calls += "probe:$kind"
            return probeResult
        }

        override suspend fun enter(credential: DeviceCredential): Boolean {
            calls += "enter:${credential.kind}"
            onEnter?.invoke(credential)
            return enterResult
        }

        override suspend fun keysRefused(): Boolean = refused
    }

    private class FakeStore : DeviceAccessStore {
        override var enabled = true
        override var localEnabled = true
        override var credentialConfigured = true
        override var attemptBlocked = false
        var cred: DeviceCredential? = DeviceCredential(CredentialKind.Pin, "1234".toCharArray(), "r1")
        var beginOk = true
        var beginCalls = 0
        var completeCalls = 0
        var releaseCalls = 0

        override fun credential(): DeviceCredential? = cred?.let {
            DeviceCredential(it.kind, it.value.copyOf(), it.revision)
        }

        override fun beginAttempt(credential: DeviceCredential): Boolean {
            beginCalls++
            if (!beginOk) return false
            attemptBlocked = true
            return true
        }

        override fun beginLocalAttempt(): Boolean {
            beginCalls++
            return beginOk
        }

        override fun completeAttempt(credential: DeviceCredential) {
            completeCalls++
            attemptBlocked = false
        }

        override fun releaseAttempt(local: Boolean) {
            releaseCalls++
            attemptBlocked = false
        }
    }

    private fun readyState() = DeviceState(true, false, false, true, true, true)
    private fun lockedState(interactive: Boolean = true, secure: Boolean = true) =
        DeviceState(interactive, true, true, secure, true, true)

    @Test
    fun wakeSaysNoButScreenComesOn() = runTest {
        var now = 0L
        val port = FakePort(lockedState(interactive = false)).apply {
            wakeResult = false
            wakeChangesInteractive = true
        }
        val engine = PhoneAccessEngine(port, FakeStore(), pollMs = 10, waitMs = 100, monotonicMillis = { now += 10; now })
        val res = engine.wake()
        assertEquals("awake", res.status)
    }

    @Test
    fun wakeSaysYesButScreenStaysOff() = runTest {
        var now = 0L
        val port = FakePort(lockedState(interactive = false)).apply { wakeResult = true }
        val engine = PhoneAccessEngine(port, FakeStore(), pollMs = 10, waitMs = 50, monotonicMillis = { now += 10; now })
        val res = engine.wake()
        assertEquals("wake_failed", res.status)
    }

    @Test
    fun credentialPageAlreadyOpenSkipsSwipeAndTap() = runTest {
        var now = 0L
        val port = FakePort(lockedState()).apply {
            showing = true
            probeResult = CredentialProbe(ready = true, detectedKind = CredentialKind.Pin)
            onEnter = { current = readyState() }
        }
        val store = FakeStore()
        val engine = PhoneAccessEngine(port, store, pollMs = 10, waitMs = 200, monotonicMillis = { now += 10; now })
        val res = engine.unlock()
        assertEquals("unlocked", res.status)
        assertTrue(res.performedUnlock)
        assertFalse("dismiss" in port.calls)
        assertFalse("reveal" in port.calls)
        assertFalse("reveal_fallback" in port.calls)
        assertEquals(1, store.beginCalls)
        assertEquals(1, store.completeCalls)
    }

    @Test
    fun permissionRevokedAfterReservationKeepsReservationAndDoesNotType() = runTest {
        var now = 0L
        var auth = true
        val port = FakePort(lockedState()).apply {
            showing = true
            probeResult = CredentialProbe(ready = true, detectedKind = CredentialKind.Pin)
        }
        val store = object : DeviceAccessStore by FakeStore() {
            override fun beginAttempt(credential: DeviceCredential): Boolean {
                auth = false
                return true
            }
        }
        val engine = PhoneAccessEngine(port, store, pollMs = 10, waitMs = 200, monotonicMillis = { now += 10; now })
        val res = engine.unlock(authorized = { auth })
        assertEquals("disabled", res.status)
        assertFalse("enter:Pin" in port.calls)
    }

    @Test
    fun keysRefusedReleasesReservation() = runTest {
        var now = 0L
        val port = FakePort(lockedState()).apply {
            showing = true
            probeResult = CredentialProbe(ready = true)
            enterResult = false
            refused = true
        }
        val store = FakeStore()
        val engine = PhoneAccessEngine(port, store, pollMs = 10, waitMs = 200, monotonicMillis = { now += 10; now })
        val res = engine.unlock()
        assertEquals(DeviceAccess.KEYS_REFUSED, res.status)
        assertEquals(1, store.releaseCalls)
        assertFalse(store.attemptBlocked)
    }

    @Test
    fun credentialKindMismatchProducesMessageInJson() = runTest {
        var now = 0L
        val port = FakePort(lockedState()).apply {
            showing = true
            probeResult = CredentialProbe(ready = false, detectedKind = CredentialKind.Password)
        }
        val engine = PhoneAccessEngine(port, FakeStore(), pollMs = 10, waitMs = 200, monotonicMillis = { now += 10; now })
        val res = engine.unlock()
        assertEquals("credential_kind_mismatch", res.status)
        val json = res.toAccessJson()
        assertEquals("pin", json["stored_kind"]?.toString()?.trim('"'))
        assertEquals("password", json["detected_kind"]?.toString()?.trim('"'))
        assertNotNull(json["message"])
    }

    @Test
    fun identityResolvesMajorSkinsAndEmulators() {
        val samsung = PhoneIdentityResolver.resolve("samsung", "samsung", "a54", "", "") {
            if (it == "ro.build.version.oneui") "60101" else null
        }
        assertEquals(VendorFamily.Samsung, samsung.family)
        assertEquals(SystemSkin.OneUI, samsung.skin)
        assertEquals("6.1", samsung.skinVersion)
        assertEquals(6, samsung.skinMajor)

        val emulator = PhoneIdentityResolver.family("unknown", "unknown", "sdk_gphone64_arm64")
        assertEquals(VendorFamily.Google, emulator)

        val redmi = PhoneIdentityResolver.resolve("unknown", "Redmi", "x", "", "V14.0.5") {
            if (it == "ro.miui.ui.version.name") "MIUI Global" else null
        }
        assertEquals(VendorFamily.Xiaomi, redmi.family)
        assertEquals(SystemSkin.MIUI, redmi.skin)
        assertEquals(14, redmi.skinMajor)

        val vivo = PhoneIdentityResolver.resolve("vivo", "vivo", "x", "OriginOS Ocean", "") { null }
        assertEquals(SystemSkin.OriginOS, vivo.skin)
        assertEquals(2, vivo.skinMajor)
    }

    @Test
    fun appAccessFailsClosedWhenUnavailable() {
        val unavailable = AppAccessState(blocked = emptySet(), shareAllowed = setOf("com.example"), available = false)
        assertEquals(AppAccessGuard.CODE_UNAVAILABLE, AppAccessGuard.denial(unavailable, "com.example")?.code)
        assertFalse(AppAccessGuard.canShare(unavailable, "com.example"))

        val normal = AppAccessState(blocked = setOf("com.bank"), shareAllowed = setOf("com.bank"), available = true)
        assertEquals(AppAccessGuard.CODE_BLOCKED, AppAccessGuard.denial(normal, "com.bank")?.code)
        assertTrue(AppAccessGuard.canShare(normal, "com.bank"))
        assertEquals(AppAccessGuard.CODE_UNVERIFIED, AppAccessGuard.denial(normal, "")?.code)
    }

    @Test
    fun selfCheckBudgetReleaseAndReportFormatting() = runTest {
        var now = 0L
        var released = 0
        val port = object : SelfCheckPort {
            override suspend fun facts() = DeviceFacts(
                manufacturer = "Google",
                model = "Pixel 8",
                androidRelease = "14",
                sdk = 34,
                abis = listOf("arm64-v8a"),
                ramBytes = 8_053_063_680L,
                screenWidth = 1080,
                screenHeight = 2400,
                wirelessDebugging = true,
                appVersion = "0.1.67",
                appBuild = "68",
                developerOptionsPage = true,
            )

            override suspend fun check(check: SelfCheck): CheckOutcome {
                now += 30_000L
                return if (check == SelfCheck.DEVICE) CheckOutcome.partial("limited", Advice.NoWirelessDebugging)
                else CheckOutcome.pass("ok\nline2")
            }

            override suspend fun release() {
                released++
            }
        }
        val runner = SelfCheckEngine(port, now = { now }, budgetMs = 70_000L)
        val state = runner.run()
        assertEquals(1, released)
        assertEquals(SelfCheckState.Phase.Done, state.phase)
        assertEquals(CheckStatus.Partial, state.of(SelfCheck.DEVICE).status)
        assertEquals(CheckStatus.Pass, state.of(SelfCheck.PERMISSIONS).status)
        assertEquals(CheckStatus.Skipped, state.of(SelfCheck.APP_LAUNCH).status)

        val report = SelfCheckReportRenderer.render(state)
        assertTrue(report.contains("7.5 GB"))
        assertTrue(report.contains("1 device: PARTIAL \u2014 limited"))
        assertEquals("[Compatibility] Android 14 Pixel 8", SelfCheckReportRenderer.issueTitle(state.facts))
    }

    @Test
    fun selfCheckTailNeverSplitsSurrogatePair() {
        val emoji = "\uD83D\uDE00" // 2 chars
        val s = "a".repeat(5) + emoji + "b".repeat(5)
        val tail = SelfCheckReportRenderer.tail(s, max = 6)
        assertNotNull(tail)
        assertFalse(Character.isLowSurrogate(tail!![1]))
    }

    @Test
    fun selfCheckCancelMarksRemainingSkippedAndStillReleases() = runTest {
        var released = 0
        val port = object : SelfCheckPort {
            override suspend fun facts() = throw RuntimeException("no facts")
            override suspend fun check(check: SelfCheck): CheckOutcome {
                delay(500)
                return CheckOutcome.pass("ok")
            }
            override suspend fun release() { released++ }
        }
        val engine = SelfCheckEngine(port)
        val job = launch {
            try {
                engine.run()
            } catch (_: CancellationException) {
            }
        }
        delay(50)
        job.cancel()
        job.join()
        assertEquals(1, released)
        assertEquals(SelfCheckState.Phase.Cancelled, engine.state.value.phase)
        assertTrue(engine.state.value.results.all { it.status == CheckStatus.Skipped })
    }
}
