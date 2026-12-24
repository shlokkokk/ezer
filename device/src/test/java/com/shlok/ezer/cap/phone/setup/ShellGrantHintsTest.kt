package com.shlok.ezer.cap.phone.setup

import com.shlok.ezer.core.device.DeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.device

class ShellGrantHintsTest {
    
    @Test
    fun picksTheVendorHintByManufacturerOrBrandAndFallsBackToGeneric() {
        assertEquals(S.device.recHintOplus, ShellGrantHints.hintFor(DeviceProfile.family("OnePlus", "OnePlus")))
        assertEquals(S.device.recHintOplus, ShellGrantHints.hintFor(DeviceProfile.family("OPPO", "OPPO")))
        assertEquals(S.device.recHintOplus, ShellGrantHints.hintFor(DeviceProfile.family("realme", "realme")))
        assertEquals(S.device.recHintXiaomi, ShellGrantHints.hintFor(DeviceProfile.family("Xiaomi", "Redmi")))
        assertEquals(S.device.recHintXiaomi, ShellGrantHints.hintFor(DeviceProfile.family("unknown", "POCO")))
        assertEquals(S.device.recHintGeneric, ShellGrantHints.hintFor(DeviceProfile.family("Google", "google")))
        assertEquals(S.device.recHintGeneric, ShellGrantHints.hintFor(DeviceProfile.family(null, null)))
        assertEquals(S.device.recHintGeneric, ShellGrantHints.hintFor(DeviceProfile.family("Xiaomi", "Xiaomi", "sdk_gphone64_arm64")))
    }
}
