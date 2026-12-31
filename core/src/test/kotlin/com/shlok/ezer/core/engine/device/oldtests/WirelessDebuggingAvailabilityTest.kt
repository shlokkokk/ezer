package com.shlok.ezer.core.engine.device.oldtests

import com.shlok.ezer.core.device.*
import com.shlok.ezer.core.device.access.*
import com.shlok.ezer.core.device.adb.*
import com.shlok.ezer.core.device.shell.*
import com.shlok.ezer.core.engine.device.*
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessDebuggingAvailabilityTest {
    @Test
    fun missingWhenTheSettingWasNeverWritten() {
        assertTrue(WirelessMissingCheck.missing(null, vendorRemovesIt = false))
        assertTrue(WirelessMissingCheck.missing(null, vendorRemovesIt = true))
    }

    @Test
    fun huaweiKeepsTheSettingButRemovesTheEntry() {
        assertTrue(WirelessMissingCheck.missing("0", vendorRemovesIt = true))
    }

    @Test
    fun otherVendorsStillTreatAWrittenZeroAsAvailable() {
        assertFalse(WirelessMissingCheck.missing("0", vendorRemovesIt = false))
    }

    @Test
    fun alreadyEnabledWirelessDebuggingIsNeverMissing() {
        assertFalse(WirelessMissingCheck.missing("1", vendorRemovesIt = true))
        assertFalse(WirelessMissingCheck.missing("1", vendorRemovesIt = false))
    }
}
