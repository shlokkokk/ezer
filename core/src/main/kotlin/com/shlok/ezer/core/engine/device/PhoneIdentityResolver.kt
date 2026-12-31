package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.DeviceProfile
import com.shlok.ezer.core.device.SystemSkin
import com.shlok.ezer.core.device.VendorFamily

/** Which kind of phone this is. The guided setup taps by these values, so an unsure answer must stay empty. */
object PhoneIdentityResolver {
    /** The system properties that name a skin, best first. The display name of the build is the last resort. */
    private class Skin(val kind: SystemSkin, vararg val properties: String, val readsDisplay: Boolean = true)

    private val SKINS = mapOf(
        VendorFamily.Xiaomi to listOf(
            Skin(SystemSkin.HyperOS, "ro.mi.os.version.name"),
            Skin(SystemSkin.MIUI, "ro.miui.ui.version.name"),
        ),
        VendorFamily.Oplus to listOf(
            Skin(SystemSkin.RealmeUI, "ro.build.version.realmeui"),
            Skin(SystemSkin.OxygenOS, "ro.oxygen.version"),
            Skin(
                SystemSkin.ColorOS, "ro.build.version.oplusrom.display", "ro.product.version",
                "ro.build.version.oplusrom", "ro.build.version.opporom",
            ),
        ),
        VendorFamily.Honor to listOf(
            Skin(
                SystemSkin.MagicOS, "ro.honor.version.magic", "ro.build.version.magic",
                "ro.build.magic.version", "ro.build.version.magicos",
            ),
        ),
        VendorFamily.Huawei to listOf(
            Skin(SystemSkin.HarmonyOS, "hw_sc.build.platform.version", readsDisplay = false),
            Skin(SystemSkin.EMUI, "ro.build.version.emui", readsDisplay = false),
        ),
    )
    private val EMULATORS = listOf("sdk_gphone", "sdk_phone")
    private val MAJOR = Regex("""^(?:V|OS)?\s*(\d{1,2})(?=$|[.\s_-])""", RegexOption.IGNORE_CASE)

    fun modelName(manufacturer: String, model: String): String {
        return (if (model.startsWith(manufacturer, ignoreCase = true)) model else "$manufacturer $model").trim()
    }

    fun family(manufacturer: String?, brand: String?, product: String? = null): VendorFamily {
        if (EMULATORS.any { product.orEmpty().trim().startsWith(it) }) return VendorFamily.Google
        return named(manufacturer) ?: named(brand) ?: VendorFamily.Generic
    }

    private fun named(maker: String?): VendorFamily? {
        val name = maker.orEmpty().trim().lowercase()
        return VendorFamily.entries.firstOrNull { name in it.names }
    }

    fun resolve(
        manufacturer: String?,
        brand: String?,
        product: String?,
        display: String,
        incremental: String,
        property: (String) -> String?,
    ): DeviceProfile {
        val family = family(manufacturer, brand, product)
        val read = { key: String -> property(key)?.trim()?.ifEmpty { null } }
        return when (family) {
            VendorFamily.Samsung -> samsung(read("ro.build.version.oneui"))
            VendorFamily.Vivo -> vivo(listOfNotNull(read("ro.vivo.os.build.display.id"), display.trim()))
            else -> SKINS[family].orEmpty().firstNotNullOfOrNull { skin ->
                val version = skin.properties.firstNotNullOfOrNull(read)
                    ?: display.trim().takeIf { skin.readsDisplay && it.startsWith(writtenName(skin.kind), ignoreCase = true) }
                version?.let {
                    val major = major(it, skin.kind) ?: if (skin.kind == SystemSkin.MIUI) major(incremental, skin.kind) else null
                    DeviceProfile(family, skin.kind, it, major)
                }
            } ?: DeviceProfile(family)
        }
    }

    /** One UI counts 60101 for 6.1. */
    private fun samsung(code: String?): DeviceProfile {
        val number = code?.toIntOrNull()?.takeIf { it >= 10_000 } ?: return DeviceProfile(VendorFamily.Samsung)
        val major = number / 10_000
        return DeviceProfile(VendorFamily.Samsung, SystemSkin.OneUI, "$major.${number / 100 % 100}", major)
    }

    private fun vivo(names: List<String>): DeviceProfile {
        val skin = SystemSkin.OriginOS
        val name = names.firstOrNull { it.startsWith(skin.label, ignoreCase = true) } ?: return DeviceProfile(VendorFamily.Vivo)
        // The second version came with a word in place of its number.
        val ocean = name.startsWith("${skin.label} Ocean", ignoreCase = true)
        return DeviceProfile(VendorFamily.Vivo, skin, name, if (ocean) 2 else major(name, skin))
    }

    fun formatRom(profile: DeviceProfile): String {
        val skin = profile.skin ?: return "${profile.family.name}, skin unknown"
        val details = listOfNotNull(skin.label, profile.skinVersion, profile.skinMajor?.let { "(major $it)" })
        return "${profile.family.name}, ${details.joinToString(" ")}"
    }

    /** The name in the build's texts. Only realme shows its users another one. */
    private fun writtenName(skin: SystemSkin): String = if (skin == SystemSkin.RealmeUI) "RealmeUI" else skin.label

    /** Only a number at the start counts, after the name of this very skin: a guess would tap at the wrong place. */
    private fun major(version: String, skin: SystemSkin): Int? {
        val names = when (skin) {
            SystemSkin.EMUI -> listOf(skin.label, "EmotionUI")
            else -> listOf(writtenName(skin))
        }
        val name = names.firstOrNull { version.startsWith(it, ignoreCase = true) }.orEmpty()
        return MAJOR.find(version.drop(name.length).trimStart(' ', '_', '-'))?.groupValues?.get(1)?.toInt()
    }
}
