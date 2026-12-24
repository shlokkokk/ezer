package com.shlok.ezer.voice.ui

import com.shlok.ezer.voice.model.SttSelectionController
import com.shlok.ezer.voice.model.TtsSelectionController
import com.shlok.ezer.voice.model.VoiceModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.voiceEngine

class VoiceModelDisplayNameTest {
    @Test fun `built-in system models map to localized name resources`() {
        assertEquals(S.voiceEngine.catalogSystemSttName, systemModelDisplayName(SttSelectionController.SYSTEM_STT_MODEL))
        assertEquals(S.voiceEngine.catalogSystemTtsName, systemModelDisplayName(TtsSelectionController.SYSTEM_TTS_MODEL))
    }

    @Test fun `user defined models keep their persisted display name`() {
        assertNull(systemModelDisplayName(VoiceModel("provider:p1", "m1", "M1")))
        assertNull(systemModelDisplayName(VoiceModel("android-system", "custom", "Custom")))
    }
}
