package com.shlok.ezer.core.engine.device.oldtests

import com.shlok.ezer.core.device.*
import com.shlok.ezer.core.device.access.*
import com.shlok.ezer.core.device.adb.*
import com.shlok.ezer.core.device.shell.*
import com.shlok.ezer.core.engine.device.*
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceProfileTest {
    @Test
    fun familyByManufacturerThenBrand() {
        assertEquals(VendorFamily.Xiaomi, PhoneIdentityResolver.family(" Redmi ", null))
        assertEquals(VendorFamily.Xiaomi, PhoneIdentityResolver.family("unknown", "POCO"))
        assertEquals(VendorFamily.Oplus, PhoneIdentityResolver.family("OnePlus", "OnePlus"))
        assertEquals(VendorFamily.Vivo, PhoneIdentityResolver.family("iQOO", null))
        assertEquals(VendorFamily.Huawei, PhoneIdentityResolver.family("HUAWEI", "HONOR"))
        assertEquals(VendorFamily.Google, PhoneIdentityResolver.family("unknown", null, "sdk_gphone64_arm64"))
        assertEquals(VendorFamily.Generic, PhoneIdentityResolver.family("nubia", "nubia"))
        assertEquals(VendorFamily.Generic, PhoneIdentityResolver.family(null, null))
    }

    @Test
    fun onlyHuaweiFamilyKeepsTheHandsetMicOpenDuringAiCalls() {
        assertEquals(true, PhoneIdentityResolver.family("HUAWEI", "HONOR").callMuteSilencesInjectedUplink)
        assertEquals(false, PhoneIdentityResolver.family("HONOR", "HONOR").callMuteSilencesInjectedUplink)
        assertEquals(listOf(VendorFamily.Huawei), VendorFamily.entries.filter { it.callMuteSilencesInjectedUplink })
    }

    @Test
    fun skinAndMajorFromPropertiesOrDisplay() {
        assertEquals(DeviceProfile(VendorFamily.Xiaomi, SystemSkin.HyperOS, "OS2.0.5", 2), resolve("Xiaomi", "ro.mi.os.version.name" to "OS2.0.5"))
        assertEquals(14, resolve("Poco", "ro.miui.ui.version.name" to "V140", incremental = "V14.0.10.0.TMQCNXM").skinMajor)
        assertEquals(SystemSkin.RealmeUI, resolve("realme", "ro.build.version.realmeui" to "V5.0", "ro.build.version.oplusrom" to "V14").skin)
        assertEquals(SystemSkin.OxygenOS, resolve("OnePlus", "ro.oxygen.version" to "15.0", "ro.build.version.oplusrom" to "V15.0").skin)
        assertEquals(15, resolve("OPPO", "ro.build.version.oplusrom" to "V15.0").skinMajor)
        assertEquals(10, resolve("HONOR", display = "MagicOS 10.0.0").skinMajor)
        assertEquals(2, resolve("vivo", "ro.vivo.os.build.display.id" to "OriginOS Ocean").skinMajor)
        assertEquals(DeviceProfile(VendorFamily.Samsung, SystemSkin.OneUI, "6.1", 6), resolve("samsung", "ro.build.version.oneui" to "60101"))
        assertEquals(SystemSkin.HarmonyOS, resolve("HUAWEI", "hw_sc.build.platform.version" to "4.0.0").skin)
        assertEquals(DeviceProfile(VendorFamily.Generic), resolve("motorola", "ro.mi.os.version.name" to "OS2.0"))
    }

    @Test
    fun romLine() {
        assertEquals("Xiaomi, HyperOS OS2.0.5 (major 2)", DeviceProfile(VendorFamily.Xiaomi, SystemSkin.HyperOS, "OS2.0.5", 2).rom)
        assertEquals("Generic, skin unknown", DeviceProfile.Generic.rom)
    }

    private fun resolve(
        manufacturer: String,
        vararg properties: Pair<String, String>,
        display: String = "test",
        incremental: String = "test",
    ) = PhoneIdentityResolver.resolve(manufacturer, null, "test", display, incremental, mapOf(*properties)::get)
}
