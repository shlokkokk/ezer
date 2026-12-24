package com.shlok.ezer.calls.ui

import com.shlok.ezer.voice.model.ThinkModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.calls

class CallModeThinkHintTest {
    @Test
    fun choosingTheLightModelSaysItFallsBackToTheMainModel() {
        assertEquals(S.calls.callModeThinkLightNote, thinkFallbackHint(ThinkModel.Light))
    }

    @Test
    fun theMainModelNeedsNoHint() {
        assertNull(thinkFallbackHint(ThinkModel.Main))
    }
}
