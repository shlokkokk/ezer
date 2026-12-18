package com.shlok.ezer.calls.ui

import com.shlok.ezer.calls.CallConfig
import com.shlok.ezer.calls.CallMsg
import com.shlok.ezer.calls.CallRuntimeState
import com.shlok.ezer.i18n.ResFileTexts
import com.shlok.ezer.i18n.UiText
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class CallSetupChecklistTest {
    private fun <T> withTexts(folder: String, tag: String, block: () -> T): T {
        val previous = UiText.source
        UiText.source = ResFileTexts(folder, Locale.forLanguageTag(tag))
        try { return block() } finally { UiText.source = previous }
    }

    
    @Test fun standbyBlockedReasonUsesCurrentUiLanguage() {
        val lockNote = "Lock screen note."
        val state = CallRuntimeState(backgroundStandbyBlockedReason = CallMsg.STANDBY_ALLOW_NOTIFICATIONS())

        withTexts("values", "en") {
            assertEquals(
                "Allow background standby notifications\n$lockNote",
                callBackgroundStandbyNote(state, lockNote),
            )
        }
    }

    @Test fun standbyBlockedReasonIsHiddenWhileStartingOrAbsent() {
        val lockNote = "Lock screen note."
        val starting = CallRuntimeState(
            backgroundStandbyStarting = true,
            backgroundStandbyBlockedReason = CallMsg.STANDBY_ALLOW_NOTIFICATIONS(),
        )
        withTexts("values", "en") {
            assertEquals(lockNote, callBackgroundStandbyNote(starting, lockNote))
            assertEquals(lockNote, callBackgroundStandbyNote(CallRuntimeState(), lockNote))
        }
    }

    
    @Test fun audioStepOnlyAfterAFailedSoundCheck() {
        val device = CallDeviceReadiness(emptyList(), CallNotificationBlock.None, CallBatteryPolicy.values().first())
        val state = CallRuntimeState(prepared = true, shellConnected = true)
        val ok = CallConfig(enabled = true)
        assertEquals(emptyList<CallSetupStep>(), callSetupMissing(ok, state, device, voiceReady = true).filter { it == CallSetupStep.Audio })
        assertEquals(listOf(CallSetupStep.Audio),
            callSetupMissing(ok.copy(audioCheckFailed = true), state, device, voiceReady = true).filter { it == CallSetupStep.Audio })
    }
}
