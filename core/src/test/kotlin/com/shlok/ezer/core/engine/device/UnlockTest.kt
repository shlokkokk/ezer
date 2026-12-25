package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.CredentialKind
import com.shlok.ezer.core.device.DeviceAccessResult
import com.shlok.ezer.core.device.DeviceAccessStore
import com.shlok.ezer.core.device.DeviceCredential
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UnlockTest {
    private fun TestScope.phone(setUp: LockSim.() -> Unit = {}) = LockSim { currentTime }.apply { pageOpen = true; setUp() }
    private fun TestScope.engine(sim: LockSim) = PhoneAccessEngine(sim, sim, monotonicMillis = { currentTime })

    private fun unlock(setUp: LockSim.() -> Unit = {}, local: Boolean = false, check: LockSim.(DeviceAccessResult) -> Unit) = runTest {
        val sim = phone(setUp)
        val result = engine(sim).run { if (local) unlockLocal(sim::authorized) else unlock(sim::authorized) }
        assertTrue("wiped", sim.allWiped)
        assertTrue("typed at most once", sim.typed.size <= 1)
        sim.check(result)
    }

    private val LockSim.navigation get() = log.filter { it in setOf("dismiss", "swipe", "tap") || it.startsWith("lockscreen") }

    @Test
    fun `case 1 and 2 - the screen counts, not what the wake call says`() = runTest {
        assertEquals("awake", engine(phone { interactive = false; notSent = setOf("wake") }).wake().status)
        val off = phone { interactive = false; wakeWorks = false }
        assertEquals("wake_failed", engine(off).wake().status)
        assertEquals(1, off.log.count { it == "wake" })
        assertTrue("five seconds", currentTime in 5_000L..5_200L)
        val on = phone()
        assertEquals("awake", engine(on).wake().status)
        assertEquals(emptyList<String>(), on.log)
    }

    @Test
    fun `case 3 - an open page is typed into without a swipe or tap`() = unlock { r ->
        assertEquals(listOf("unlocked", true), listOf(r.status, r.performedUnlock))
        assertEquals(listOf("showing", "credential", "probe", "begin", "reserved=true", "enter", "complete"), log)
    }

    @Test
    fun `case 4 - a page that was promised and does not show still gets its dismiss`() = unlock({ pageOpen = false; opener = "dismiss" }) { r ->
        assertEquals("unlocked", r.status)
        assertEquals(listOf("lockscreen:false", "dismiss"), navigation)
    }

    @Test
    fun `case 5 - only a fingerprint gives one swipe, one tap, and an honest answer`() =
        unlock({ pageOpen = false; field = null; notSent = setOf("lockscreen:false") }) { r ->
            assertEquals("unsupported_keyguard", r.status)
            assertEquals(listOf(1, 1), listOf(log.count { it == "swipe" }, log.count { it == "tap" }))
            assertEquals(emptyList<String>(), typed)
            assertFalse(attemptBlocked)
        }

    @Test
    fun `case 6 - a step that was not sent is followed by the next at once`() = unlock({
        pageOpen = false; field = null; notSent = setOf("lockscreen:false", "swipe")
    }) { r ->
        assertEquals("unsupported_keyguard", r.status)
        val lines = r.keyguardDiagnostics
        assertTrue("$lines", "reveal_credential[sent=false,elapsed_ms=0,attempts=1]" in lines && "reveal_credential_fallback[sent=true,elapsed_ms=0,attempts=1]" in lines)
    }

    @Test
    fun `case 7 - a search without an answer moves nothing`() = unlock({ pageOpen = false; opener = "lockscreen:false"; probeSilentTimes = 1_000 }) { r ->
        assertEquals("unsupported_keyguard", r.status)
        assertEquals(listOf("lockscreen:false"), navigation)
    }

    @Test
    fun `case 8 - a field that comes after the five seconds is not used`() = unlock({ fieldReadyAt = 5_100 }) { r ->
        assertEquals("unsupported_keyguard", r.status)
        assertFalse("begin" in log)
    }

    @Test
    fun `case 9 - a phone unlocked by hand is not ours to lock`() = unlock({ fieldReadyAt = 4_000; userUnlocksAt = 1_000 }) { r ->
        assertEquals(listOf("unlocked", false), listOf(r.status, r.performedUnlock))
        assertEquals(emptyList<String>(), typed)
    }

    @Test
    fun `case 10 and 12 - two at once type once, and the second asks again whether it may`() = runTest {
        val sim = phone { opensAfterMs = 1_000 }
        val engine = engine(sim)
        val first = async { engine.unlock { true } }
        val second = async { engine.unlock { currentTime < 500 } }
        assertEquals("unlocked", first.await().status)
        assertEquals("disabled", second.await().status)
        assertEquals(1, sim.typed.size)
        val again = phone()
        val both = List(2) { async { engine(again).unlock() } }.map { it.await().status }
        assertEquals(1, again.typed.size)
        assertTrue("$both", "unlocked" in both)
    }

    @Test
    fun `case 11 and every other moment - a permission that is taken away stops everything`() {
        for (slow in listOf(0L, 37L)) for (at in 0..70) runTest {
            // Taken away at the n-th question, so every place that asks is hit once.
            val sim = phone { pageOpen = false; opener = "swipe"; interactive = false; callMs = slow }
            var asked = 0
            val result = engine(sim).unlock { asked++ < at }
            assertTrue("$at wiped", sim.allWiped)
            if (asked > at) {
                assertEquals("$at", "disabled", result.status)
                assertEquals("$at nothing typed", emptyList<String>(), sim.typed)
                assertEquals("$at a reservation stays", "begin" in sim.log, sim.attemptBlocked)
            } else assertEquals("unlocked", result.status)
        }
    }

    @Test
    fun `a cancel at any call wipes the credential and gives nothing back`() {
        var typedThenCancelled = 0
        for (at in 0..60) runTest {
            val sim = phone { pageOpen = false; opener = "swipe"; interactive = false; cancelsAt = at; typingFails = at % 2 == 0 }
            val ended = try { engine(sim).unlock().status } catch (e: CancellationException) { "cancelled" }
            assertTrue("$at wiped", sim.allWiped)
            assertTrue(sim.typed.size <= 1)
            // A cancel made up by a call is an error of that call or ends the unlock. Neither may free the attempt.
            if (ended != "unlocked" && "begin" in sim.log) {
                typedThenCancelled++
                assertTrue("$at stays reserved", sim.attemptBlocked)
            }
        }
        assertTrue(typedThenCancelled > 0)
    }

    @Test
    fun `a real cancel while typing goes through, wiped and still reserved`() = runTest {
        val sim = phone { callMs = 100 }
        val job = launch { engine(sim).unlock() }
        while ("enter" !in sim.log) advanceTimeBy(10)
        job.cancel()
        runCurrent()
        assertTrue(job.isCancelled && job.isCompleted)
        assertTrue(sim.allWiped && sim.attemptBlocked)
        assertEquals(1, sim.typed.size)
    }

    @Test
    fun `case 13 - a wrong PIN is tried once and then blocked, before it is even loaded`() = runTest {
        val sim = phone { secret = "9999" }
        assertEquals("unlock_failed", engine(sim).unlock().status)
        val loads = sim.log.count { it == "credential" }
        repeat(3) { assertEquals("attempt_blocked", engine(sim).unlock().status) }
        assertEquals(1, sim.typed.size)
        assertEquals(loads, sim.log.count { it == "credential" })
    }

    @Test
    fun `case 14 - keys refused by Android cost no attempt`() = unlock({ refusesKeys = true }) { r ->
        assertEquals("key_inject_denied", r.status)
        assertFalse(attemptBlocked || r.attemptBlocked)
    }

    @Test
    fun `typing that fails for another reason keeps the attempt`() = unlock({ typingFails = true; secret = "9999" }) { r ->
        assertEquals("input_failed", r.status)
        assertTrue(attemptBlocked)
    }

    @Test
    fun `case 15 - another kind of lock is named, and no attempt is used`() = unlock({ field = CredentialKind.Password }) { r ->
        assertEquals("credential_kind_mismatch", r.status)
        assertEquals(listOf(CredentialKind.Pin, CredentialKind.Password), listOf(r.storedKind, r.detectedKind))
        assertFalse("begin" in log)
        val json = r.toAccessJson().toString()
        assertTrue(json, "\"message\"" in json && "\"stored_kind\":\"pin\"" in json && "\"detected_kind\":\"password\"" in json)
    }

    @Test
    fun `case 16 - a screen that goes off ends the search`() = unlock({ field = CredentialKind.Password; screenOffAt = 700 }) { r ->
        assertEquals("unsupported_keyguard", r.status)
        assertFalse("begin" in log)
    }

    @Test
    fun `after an unlock by us the phone is always locked again`() {
        // Some phones take a PIN without Enter, and then the typing says "failed" although it worked.
        unlock({ typingFails = true; opensAfterMs = 0 }) { r -> assertEquals(listOf("unlocked", true, false), listOf(r.status, r.performedUnlock, attemptBlocked)) }
        unlock({ interactive = false; locked = false; pageOpen = false; opensOnDismiss = true; notSent = setOf("lockscreen:true") }) { r -> assertEquals(listOf("unlocked", true), listOf(r.status, r.performedUnlock)) }
        unlock({ secure = false; locked = false; opensOnDismiss = true }) { r -> assertEquals(listOf("unlocked", true), listOf(r.status, r.performedUnlock)) }
        unlock({ opensAfterMs = 60_000 }) { r -> assertEquals("it may still open", listOf("unlock_failed", true), listOf(r.status, r.performedUnlock)) }
        unlock({ keyguard = false; locked = false }) { r -> assertEquals("it was open before", listOf("unlocked", false), listOf(r.status, r.performedUnlock)) }
    }

    @Test
    fun `settings that break do not hide what happened to the phone`() {
        unlock({ storeBreaks = setOf("complete") }) { r -> assertEquals(listOf("unlocked", true), listOf(r.status, r.performedUnlock)) }
        unlock({ storeBreaks = setOf("begin") }) { r -> assertEquals(listOf("attempt_blocked", 0), listOf(r.status, typed.size)) }
        unlock({ storeBreaks = setOf("release:false"); refusesKeys = true }) { r -> assertEquals("key_inject_denied", r.status) }
        unlock({ storeBreaks = setOf("credential") }) { r -> assertEquals("credential_unavailable", r.status) }
    }

    @Test
    fun `a call that breaks at any place is no crash`() {
        for (at in 0..60) unlock({ pageOpen = false; opener = "swipe"; interactive = false; breaksAt = setOf(at) }) { r ->
            assertTrue("$at ${r.status}", r.status in setOf("unlocked", "device_unavailable", "wake_failed", "input_failed", "unsupported_keyguard"))
            if (r.status != "unlocked" && "begin" in log) assertTrue(attemptBlocked)
        }
    }

    @Test
    fun `everything that stands in the way is told before anything is sent`() {
        val cases = listOf<Pair<LockSim.() -> Unit, String>>(
            Pair({ enabled = false }, "disabled"), Pair({ breaksAt = setOf(0) }, "device_unavailable"), Pair({ userUnlocked = false; helperThere = false }, "first_unlock_required"),
            Pair({ helperThere = false }, "helper_unavailable"), Pair({ attemptBlocked = true }, "attempt_blocked"), Pair({ credentialConfigured = false; stored = null }, "credential_required"),
            Pair({ stored = null }, "credential_required"), Pair({ stored = CredentialKind.Pin to "12a4" }, "credential_unavailable"),
        )
        for ((setUp, status) in cases) unlock(setUp) { r ->
            assertEquals(status, r.status)
            assertEquals(status, emptyList<String>(), log - setOf("showing", "credential"))
        }
        unlock({ enabled = false }, local = true) { r -> assertEquals("the local switch counts for a local unlock", "unlocked", r.status) }
        unlock({ attemptBlocked = true }, local = true) { r -> assertEquals("unlocked", r.status) }
    }

    @Test
    fun `settings that cannot be read allow nothing`() = runTest {
        val sim = phone()
        val broken = object : DeviceAccessStore by sim {
            override val enabled: Boolean get() = error("settings file")
            override val localEnabled: Boolean get() = error("settings file")
            override val credentialConfigured: Boolean get() = error("settings file")
            override val attemptBlocked: Boolean get() = error("settings file")
        }
        val engine = PhoneAccessEngine(sim, broken, monotonicMillis = { currentTime })
        assertEquals(List(3) { "disabled" }, listOf(engine.unlock(), engine.unlockLocal(), engine.wake()).map { it.status })
        assertEquals("state", engine.state().status)
        assertEquals(emptyList<String>(), sim.log)
    }

    @Test
    fun `what we opened stays ours when the permission goes at that moment`() = runTest {
        val sim = phone { locked = false; opensOnDismiss = true; pageOpen = false; notSent = setOf("lockscreen:false") }
        val result = engine(sim).unlock { sim.keyguard }
        assertEquals(listOf("disabled", true), listOf(result.status, result.performedUnlock))
    }

    @Test
    fun `no text ever holds the credential`() = unlock({ typingFails = true; secret = "0000" }) { r ->
        for (text in listOf(r.toString(), r.toAccessJson().toString(), DeviceCredential(CredentialKind.Pin, "2468".toCharArray()).toString())) assertFalse(text, "2468" in text)
    }

    @Test
    fun `only plain PINs and passwords are typed`() {
        fun ok(kind: CredentialKind, text: String) = PhoneAccessEngine.isValidCredential(kind, text.toCharArray())
        assertEquals(listOf(false, true, true, false), listOf("123", "1234", "1".repeat(16), "1".repeat(17)).map { ok(CredentialKind.Pin, it) })
        assertEquals(listOf(false, true, true, false), listOf("abc", "a b~", "x".repeat(64), "x".repeat(65)).map { ok(CredentialKind.Password, it) })
        assertFalse(ok(CredentialKind.Pin, "12\u066345") || ok(CredentialKind.Password, "p\u00e4ssword") || ok(CredentialKind.Password, "a\nbcd"))
    }
}
