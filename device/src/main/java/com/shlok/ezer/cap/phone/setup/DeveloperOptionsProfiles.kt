package com.shlok.ezer.cap.phone.setup

import com.shlok.ezer.core.engine.device.PhoneIdentityResolver
import com.shlok.ezer.core.device.DeviceProfile
import com.shlok.ezer.core.device.SystemSkin
import com.shlok.ezer.core.device.VendorFamily
import com.shlok.ezer.device.DeviceProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class DeveloperOptionsStart { AboutPhone, DeveloperOptions }

enum class DeveloperOptionsAction { TapVersion, EnableSwitch }

enum class WirelessSetupLayout { Standard, DetailsSwitch, DeveloperOptionsSwitch }

data class DeveloperOptionsProfile(
    val start: DeveloperOptionsStart,
    val intermediateLabels: Set<String> = emptySet(),
    val targetLabels: Set<String>,
    val action: DeveloperOptionsAction,
    val targetResourceNames: Set<String> = emptySet(),
    val maxVersionTaps: Int = 9,
    val wirelessLayout: WirelessSetupLayout = WirelessSetupLayout.DetailsSwitch,
)

object DeveloperOptionsProfiles {
    private val buildNumberLabels = setOf("Build number")
    private val aosp = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        targetLabels = buildNumberLabels,
        action = DeveloperOptionsAction.TapVersion,
        targetResourceNames = setOf("build_number"),
        maxVersionTaps = 7,
        wirelessLayout = WirelessSetupLayout.Standard,
    )
    private val oneUi = aosp.copy(intermediateLabels = setOf("Software information"))
    private val hyperOs = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        targetLabels = setOf("OS version"),
        action = DeveloperOptionsAction.TapVersion,
    )
    private val miui = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        targetLabels = setOf("MIUI version"),
        action = DeveloperOptionsAction.TapVersion,
    )
    private val colorOs = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        intermediateLabels = setOf("Version", "Version information", "Version info"),
        targetLabels = buildNumberLabels,
        action = DeveloperOptionsAction.TapVersion,
        targetResourceNames = setOf("build_number"),
    )
    private val magicOs = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.AboutPhone,
        targetLabels = buildNumberLabels,
        action = DeveloperOptionsAction.TapVersion,
        targetResourceNames = setOf("build_number"),
    )
    private val originOs = DeveloperOptionsProfile(
        start = DeveloperOptionsStart.DeveloperOptions,
        targetLabels = setOf("Developer options"),
        action = DeveloperOptionsAction.EnableSwitch,
        targetResourceNames = setOf("development_settings_title"),
    )

    suspend fun forDevice(): DeveloperOptionsProfile? = withContext(Dispatchers.IO) { forProfile(DeviceProfiles.current) }

    internal fun resolve(
        manufacturer: String,
        product: String,
        display: String,
        incremental: String,
        property: (String) -> String?,
    ): DeveloperOptionsProfile? = forProfile(PhoneIdentityResolver.resolve(manufacturer, null, product, display, incremental, property))

    internal fun forProfile(device: DeviceProfile): DeveloperOptionsProfile? {
        val major = device.skinMajor
        return when (device.family) {
            VendorFamily.Google -> aosp
            VendorFamily.Xiaomi -> when (device.skin) {
                SystemSkin.HyperOS -> hyperOs.takeIf { major.isIn(1..4) }
                SystemSkin.MIUI -> when (major) {
                    12 -> miui.copy(wirelessLayout = WirelessSetupLayout.DeveloperOptionsSwitch)
                    13, 14 -> miui
                    else -> null
                }
                else -> null
            }
            VendorFamily.Oplus -> when (device.skin) {
                SystemSkin.RealmeUI -> when (major) {
                    in 2..6 -> colorOs
                    7 -> colorOs.copy(wirelessLayout = WirelessSetupLayout.DeveloperOptionsSwitch)
                    else -> null
                }
                SystemSkin.ColorOS -> when (major) {
                    in 11..15 -> colorOs
                    16, 17 -> colorOs.copy(wirelessLayout = WirelessSetupLayout.DeveloperOptionsSwitch)
                    else -> null
                }
                else -> null
            }
            VendorFamily.Honor -> magicOs.takeIf { device.skin == SystemSkin.MagicOS && major.isIn(7..11) }
            VendorFamily.Vivo -> originOs.takeIf { device.skin == SystemSkin.OriginOS && major.isIn(1..7) }
            VendorFamily.Samsung -> oneUi
            VendorFamily.Huawei, VendorFamily.Generic -> aosp
        }
    }

    private fun Int?.isIn(range: IntRange): Boolean = this != null && this in range
}
