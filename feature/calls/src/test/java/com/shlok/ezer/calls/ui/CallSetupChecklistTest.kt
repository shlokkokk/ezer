package com.shlok.ezer.calls.ui

import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.calls.CallConfig
import com.shlok.ezer.calls.CallMsg
import com.shlok.ezer.calls.CallRuntimeState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CallSetupChecklistTest {
    @get:Rule val strings = EnglishStrings()

    
    @Test fun standbyBlockedReasonUsesCurrentUiLanguage() {
        val lockNote = "Lock screen note."
        val state = CallRuntimeState(backgroundStandbyBlockedReason = CallMsg.STANDBY_ALLOW_NOTIFICATIONS())

        assertEquals(
            "Allow background standby notifications\n$lockNote",
            callBackgroundStandbyNote(state, lockNote),
        )
    }

    @Test fun standbyBlockedReasonIsHiddenWhileStartingOrAbsent() {
        val lockNote = "Lock screen note."
        val starting = CallRuntimeState(
            backgroundStandbyStarting = true,
            backgroundStandbyBlockedReason = CallMsg.STANDBY_ALLOW_NOTIFICATIONS(),
        )
        assertEquals(lockNote, callBackgroundStandbyNote(starting, lockNote))
        assertEquals(lockNote, callBackgroundStandbyNote(CallRuntimeState(), lockNote))
    }

    
    @Test fun audioStepOnlyAfterAFailedSoundCheck() {
        val device = CallDeviceReadiness(emptyList(), CallNotificationBlock.None, CallBatteryPolicy.values().first())
        val state = CallRuntimeState(prepared = true, shellConnected = true)
        val ok = CallConfig(enabled = true)
        assertEquals(emptyList<CallSetupStep>(), callSetupMissing(ok, state, device, voiceReady = true).filter { it == CallSetupStep.Audio })
        assertEquals(listOf(CallSetupStep.Audio),
            callSetupMissing(ok.copy(audioCheckFailed = true), state, device, voiceReady = true).filter { it == CallSetupStep.Audio })
    }

    @Test fun aSetupThatAndroidDroppedIsAStepAgainAlsoWithEveryPermission() {
        val device = CallDeviceReadiness(emptyList(), CallNotificationBlock.None, CallBatteryPolicy.Unrestricted)
        val on = CallConfig(enabled = true)
        assertEquals(emptyList<CallSetupStep>(), callSetupMissing(on, CallRuntimeState(prepared = true, shellConnected = true), device, voiceReady = true))
        assertEquals(listOf(CallSetupStep.Phone), callSetupMissing(on, CallRuntimeState(prepared = false, shellConnected = true), device, voiceReady = true))
        assertEquals(listOf(CallSetupStep.Voice, CallSetupStep.Phone, CallSetupStep.Helper), callSetupMissing(on, CallRuntimeState(),
            device.copy(missingPhonePermissions = listOf("android.permission.CALL_PHONE")), voiceReady = false))
    }

    @Test fun aSetupThatFailsOnceIsTriedAgainAndStopsWhenItWorks() = kotlinx.coroutines.runBlocking {
        var tries = 0
        com.shlok.ezer.calls.repeatUntil(listOf(0L, 1L, 1L, 1L), wanted = { true }, done = { tries == 2 }) { tries++ }
        assertEquals(2, tries)
        com.shlok.ezer.calls.repeatUntil(listOf(0L, 1L), wanted = { true }, done = { false }) { tries++ }
        assertEquals("it gives up in the end", 4, tries)
        com.shlok.ezer.calls.repeatUntil(listOf(0L, 1L), wanted = { false }, done = { false }) { tries++ }
        assertEquals("calls were turned off", 4, tries)
    }
}
