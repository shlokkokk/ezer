package com.shlok.ezer.cap.phone.setup

import com.shlok.ezer.device.R as DeviceR
import com.shlok.ezer.core.device.DeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Test

class ShellGrantHintsTest {
    
    @Test
    fun picksTheVendorHintByManufacturerOrBrandAndFallsBackToGeneric() {
        assertEquals(DeviceR.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("OnePlus", "OnePlus")))
        assertEquals(DeviceR.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("OPPO", "OPPO")))
        assertEquals(DeviceR.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("realme", "realme")))
        assertEquals(DeviceR.string.rec_hint_xiaomi, ShellGrantHints.hintFor(DeviceProfile.family("Xiaomi", "Redmi")))
        assertEquals(DeviceR.string.rec_hint_xiaomi, ShellGrantHints.hintFor(DeviceProfile.family("unknown", "POCO")))
        assertEquals(DeviceR.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family("Google", "google")))
        assertEquals(DeviceR.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family(null, null)))
        assertEquals(DeviceR.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family("Xiaomi", "Xiaomi", "sdk_gphone64_arm64")))
    }
}
