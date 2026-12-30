package com.shlok.ezer.cap.phone.setup

import com.shlok.ezer.strings.EnglishStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AssistOutcomeTest {
    @get:Rule val texts = EnglishStrings()

    @Test
    fun theFurthestThingThatWorkedSaysWhereItStopped() {
        assertEquals(AssistOutcome.PairingRow, AssistOutcome.wireless(enabled = true, tapped = true, wifi = false))
        assertEquals(AssistOutcome.NoWifi, AssistOutcome.wireless(enabled = false, tapped = true, wifi = false))
        assertEquals(AssistOutcome.WirelessSwitch, AssistOutcome.wireless(enabled = false, tapped = true, wifi = true))
        assertEquals(AssistOutcome.WirelessRow, AssistOutcome.wireless(enabled = null, tapped = false, wifi = true))
    }

    @Test
    fun everyFailureHasItsOwnWords() {
        val failures = AssistOutcome.entries.filter { it.failed }
        assertTrue(failures.all { it.why.isNotBlank() })
        assertEquals(failures.size, failures.map { it.why }.distinct().size)
    }
}
