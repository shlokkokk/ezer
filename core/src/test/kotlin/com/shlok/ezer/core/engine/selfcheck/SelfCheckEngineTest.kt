package com.shlok.ezer.core.engine.selfcheck

import com.shlok.ezer.core.selfcheck.Advice
import com.shlok.ezer.core.selfcheck.CheckOutcome
import com.shlok.ezer.core.selfcheck.CheckStatus
import com.shlok.ezer.core.selfcheck.DeviceFacts
import com.shlok.ezer.core.selfcheck.SelfCheck
import com.shlok.ezer.core.selfcheck.SelfCheckPort
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfCheckEngineTest {
    private fun facts(sdk: Int = 34, wireless: Boolean? = true, unavailable: Boolean = false) = DeviceFacts(
        manufacturer = "Acme",
        model = "Phone X",
        androidRelease = "14",
        sdk = sdk,
        abis = listOf("arm64-v8a"),
        ramBytes = 8L * 1024 * 1024 * 1024,
        screenWidth = 1080,
        screenHeight = 2400,
        wirelessDebugging = wireless,
        appVersion = "1.0.0",
        appBuild = "100",
        phoneControlUnavailable = unavailable,
    )

    private class FakePort(
        private val deviceFacts: DeviceFacts,
        private val handler: suspend (SelfCheck) -> CheckOutcome = { CheckOutcome.pass("ok") },
    ) : SelfCheckPort {
        var released = false
        override suspend fun facts(): DeviceFacts = deviceFacts
        override suspend fun check(check: SelfCheck): CheckOutcome = handler(check)
        override suspend fun release() { released = true }
    }

    @Test
    fun allChecksPassAndReleaseCalled() = runTest {
        val port = FakePort(facts())
        val runner = SelfCheckEngineRunner(port, now = { testScheduler.currentTime })
        val final = runner.run()
        assertEquals(SelfCheckEngineState.Phase.Done, final.phase)
        assertTrue(final.ended)
        assertTrue(port.released)
        assertTrue(final.results.all { it.status == CheckStatus.Pass })
    }

    @Test
    fun oldAndroidSkipsDependentChecks() = runTest {
        val port = FakePort(facts(sdk = 30))
        val final = SelfCheckEngineRunner(port, now = { testScheduler.currentTime }).run()
        assertEquals(CheckStatus.Fail, final.of(SelfCheck.DEVICE).status)
        assertEquals(Advice.PhoneTooOld, final.of(SelfCheck.DEVICE).advice)
        assertEquals(CheckStatus.Skipped, final.of(SelfCheck.HELPER).status)
        assertEquals(SelfCheck.DEVICE, final.of(SelfCheck.HELPER).blockedBy)
        assertTrue(port.released)
    }

    @Test
    fun timeoutIsRecordedAsFailAndExhaustsBudget() = runTest {
        val port = FakePort(facts()) { c ->
            if (c == SelfCheck.HELPER) delay(30_000L)
            CheckOutcome.pass("ok")
        }
        val final = SelfCheckEngineRunner(port, now = { testScheduler.currentTime }, budgetMs = 100L).run()
        assertEquals(CheckStatus.Fail, final.of(SelfCheck.HELPER).status)
        assertEquals(Advice.TimedOut, final.of(SelfCheck.HELPER).advice)
        assertEquals(CheckStatus.Skipped, final.of(SelfCheck.BROWSER).status)
        assertEquals(Advice.OutOfTime, final.of(SelfCheck.BROWSER).advice)
        assertTrue(port.released)
    }

    @Test
    fun reportRedactsSecretsClipsTo200AndHasNoEmDash() = runTest {
        val longDetail = "x".repeat(300) + " token sk-1234567890abcdefghijklmnop"
        val port = FakePort(facts()) { CheckOutcome.pass(longDetail) }
        val final = SelfCheckEngineRunner(port, now = { testScheduler.currentTime }).run()
        val line = SelfCheckEngineReport.line(final.of(SelfCheck.DEVICE))
        val detailPart = line.substringAfter(" - ")
        assertTrue(detailPart.length <= 200)
        val text = SelfCheckEngineReport.render(final)
        assertFalse(text.contains("sk-1234567890abcdefghijklmnop"))
        assertFalse(text.contains('\u2014'))
        assertTrue(text.contains("Ezer self-check 1.0.0"))
    }
}
