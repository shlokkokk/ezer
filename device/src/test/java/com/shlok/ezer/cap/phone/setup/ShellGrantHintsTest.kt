package com.shlok.ezer.cap.phone.setup

import com.shlok.ezer.core.engine.device.PhoneIdentityResolver
import com.shlok.ezer.core.device.DeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.device

class ShellGrantHintsTest {
    
    @Test
    fun picksTheVendorHintByManufacturerOrBrandAndFallsBackToGeneric() {
        assertEquals(S.device.recHintOplus, ShellGrantHints.hintFor(PhoneIdentityResolver.family("OnePlus", "OnePlus")))
        assertEquals(S.device.recHintOplus, ShellGrantHints.hintFor(PhoneIdentityResolver.family("OPPO", "OPPO")))
        assertEquals(S.device.recHintOplus, ShellGrantHints.hintFor(PhoneIdentityResolver.family("realme", "realme")))
        assertEquals(S.device.recHintXiaomi, ShellGrantHints.hintFor(PhoneIdentityResolver.family("Xiaomi", "Redmi")))
        assertEquals(S.device.recHintXiaomi, ShellGrantHints.hintFor(PhoneIdentityResolver.family("unknown", "POCO")))
        assertEquals(S.device.recHintGeneric, ShellGrantHints.hintFor(PhoneIdentityResolver.family("Google", "google")))
        assertEquals(S.device.recHintGeneric, ShellGrantHints.hintFor(PhoneIdentityResolver.family(null, null)))
        assertEquals(S.device.recHintGeneric, ShellGrantHints.hintFor(PhoneIdentityResolver.family("Xiaomi", "Xiaomi", "sdk_gphone64_arm64")))
    }
}
