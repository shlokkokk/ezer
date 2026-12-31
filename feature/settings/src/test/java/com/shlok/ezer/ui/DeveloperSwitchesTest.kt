package com.shlok.ezer.ui

import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.settings.ui.DeveloperSwitches
import com.shlok.ezer.strings.EnglishStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DeveloperSwitchesTest {
    @get:Rule val texts = EnglishStrings()

    
    @Test
    fun onlyUnsettledSwitchesRemain() {
        assertEquals(listOf("deep-links"), DeveloperSwitches.experimental(SpeedFlags.OFF).map { it.id })
    }

    
    @Test
    fun toggleChangesOnlyItsOwnFlag() {
        val base = SpeedFlags(inlineScreen = true, batchSteps = true, replay = true, lightSteps = true, adaptiveVision = true, tablesAtBirth = true)
        val sw = DeveloperSwitches.experimental(base).single()
        assertFalse(sw.checked)
        assertEquals(base.copy(deepLinks = true), sw.change(true))
        assertTrue(DeveloperSwitches.experimental(base.copy(deepLinks = true)).single().checked)
    }
}
