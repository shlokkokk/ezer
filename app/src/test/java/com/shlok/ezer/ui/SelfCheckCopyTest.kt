package com.shlok.ezer.ui

import com.shlok.ezer.about.Diagnostics
import com.shlok.ezer.core.selfcheck.Advice
import com.shlok.ezer.core.selfcheck.CheckResult
import com.shlok.ezer.core.selfcheck.CheckStatus
import com.shlok.ezer.core.selfcheck.DeviceFacts
import com.shlok.ezer.core.selfcheck.SelfCheck
import com.shlok.ezer.core.engine.selfcheck.SelfCheckEngineReport
import com.shlok.ezer.core.engine.selfcheck.SelfCheckEngineState
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.selfcheck.ui.SelfCheckCopy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SelfCheckCopyTest {
    @get:Rule val texts = EnglishStrings()

    private val jargon = listOf("shell", "Binder", "uid", "adb", "SDK", "ABI")

    
    @Test
    fun reportIsSanitizedLikeDiagnostics() {
        val facts = DeviceFacts("Acme", "Phone 7", "14", 34, listOf("arm64-v8a"), 8L shl 30, 1080, 2400, true, "0.1.21", "abc1234")
        val state = SelfCheckEngineState(
            SelfCheckEngineState.Phase.Done,
            SelfCheck.entries.map { CheckResult(it, CheckStatus.Pass, "ok") }.toMutableList().also {
                it[SelfCheck.HELPER.ordinal] = CheckResult(SelfCheck.HELPER, CheckStatus.Fail, "connect 192.168.1.20:37011 failed, token=abcdef123456 me@example.com", Advice.Error)
            },
            facts, 30_000,
        )
        val text = SelfCheckEngineReport.render(state, Diagnostics::sanitize)
        assertFalse(text.contains("192.168"))
        assertFalse(text.contains("me@example.com"))
        assertFalse(text.contains("abcdef123456"))
        assertTrue(text.contains("3 helper: FAIL - connect <ip> failed"))
    }

    
    @Test
    fun keyInjectDeniedSaysWhyAndWhereToFixIt() {
        val line = SelfCheckCopy.line(CheckResult(SelfCheck.ACTIONS, CheckStatus.Fail, "back failed", Advice.KeyInjectDenied))
        assertTrue(line, line.contains("doesn’t have permission to inject keys"))
        assertTrue(line, line.contains("Developer options"))
        jargon.forEach { assertFalse("“$it” in: $line", line.contains(it, ignoreCase = true)) }
    }
}
