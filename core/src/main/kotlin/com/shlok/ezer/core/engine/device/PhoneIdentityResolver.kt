package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.DeviceProfile
import com.shlok.ezer.core.device.SystemSkin
import com.shlok.ezer.core.device.VendorFamily

/**
 * Resolves phone vendor family, system skin, major version, and display model name from build fields.
 */
object PhoneIdentityResolver {

    fun modelName(manufacturer: String, model: String): String {
        val mfg = manufacturer.trim()
        val mdl = model.trim()
        if (mfg.isEmpty()) return mdl
        if (mdl.isEmpty()) return mfg
        return if (mdl.startsWith(mfg, ignoreCase = true)) mdl else "$mfg $mdl"
    }

    fun family(manufacturer: String?, brand: String?, product: String? = null): VendorFamily {
        val prod = product?.trim()?.lowercase().orEmpty()
        if (prod.startsWith("sdk_gphone") || prod.startsWith("sdk_phone")) {
            return VendorFamily.Google
        }
        matchWholeWord(manufacturer)?.let { return it }
        matchWholeWord(brand)?.let { return it }
        return VendorFamily.Generic
    }

    fun resolve(
        manufacturer: String?,
        brand: String?,
        product: String?,
        display: String,
        incremental: String,
        property: (String) -> String?,
    ): DeviceProfile {
        val fam = family(manufacturer, brand, product)
        fun prop(key: String): String? = property(key)?.trim()?.takeIf { it.isNotEmpty() }
        val disp = display.trim()
        val inc = incremental.trim()

        return when (fam) {
            VendorFamily.Xiaomi -> resolveXiaomi(disp, inc, ::prop)
            VendorFamily.Oplus -> resolveOplus(disp, ::prop)
            VendorFamily.Honor -> resolveHonor(disp, ::prop)
            VendorFamily.Vivo -> resolveVivo(disp, ::prop)
            VendorFamily.Samsung -> resolveSamsung(::prop)
            VendorFamily.Huawei -> resolveHuawei(::prop)
            VendorFamily.Google, VendorFamily.Generic -> DeviceProfile(fam)
        }
    }

    fun formatRom(profile: DeviceProfile): String {
        val famName = profile.family.name
        val skin = profile.skin ?: return "$famName, skin unknown"
        val ver = profile.skinVersion?.let { " $it" }.orEmpty()
        val maj = profile.skinMajor?.let { " (major $it)" }.orEmpty()
        return "$famName, ${skin.label}$ver$maj"
    }

    private fun resolveXiaomi(display: String, incremental: String, prop: (String) -> String?): DeviceProfile {
        val hyper = prop("ro.mi.os.version.name") ?: display.takeIf { it.startsWith(SystemSkin.HyperOS.label, ignoreCase = true) }
        if (hyper != null) {
            return DeviceProfile(VendorFamily.Xiaomi, SystemSkin.HyperOS, hyper, parseMajor(hyper))
        }
        val miui = prop("ro.miui.ui.version.name") ?: display.takeIf { it.startsWith(SystemSkin.MIUI.label, ignoreCase = true) }
        if (miui != null) {
            val maj = parseMajor(miui) ?: parseMajor(incremental)
            return DeviceProfile(VendorFamily.Xiaomi, SystemSkin.MIUI, miui, maj)
        }
        return DeviceProfile(VendorFamily.Xiaomi)
    }

    private fun resolveOplus(display: String, prop: (String) -> String?): DeviceProfile {
        val realme = prop("ro.build.version.realmeui") ?: display.takeIf { it.startsWith(SystemSkin.RealmeUI.label, ignoreCase = true) }
        if (realme != null) {
            return DeviceProfile(VendorFamily.Oplus, SystemSkin.RealmeUI, realme, parseMajor(realme))
        }
        val oxygen = prop("ro.oxygen.version") ?: display.takeIf { it.startsWith(SystemSkin.OxygenOS.label, ignoreCase = true) }
        if (oxygen != null) {
            return DeviceProfile(VendorFamily.Oplus, SystemSkin.OxygenOS, oxygen, parseMajor(oxygen))
        }
        val color = prop("ro.build.version.oplusrom.display")
            ?: prop("ro.product.version")
            ?: prop("ro.build.version.oplusrom")
            ?: prop("ro.build.version.opporom")
            ?: display.takeIf { it.startsWith(SystemSkin.ColorOS.label, ignoreCase = true) }
        if (color != null) {
            return DeviceProfile(VendorFamily.Oplus, SystemSkin.ColorOS, color, parseMajor(color))
        }
        return DeviceProfile(VendorFamily.Oplus)
    }

    private fun resolveHonor(display: String, prop: (String) -> String?): DeviceProfile {
        val magic = prop("ro.honor.version.magic")
            ?: prop("ro.build.version.magic")
            ?: prop("ro.build.magic.version")
            ?: prop("ro.build.version.magicos")
            ?: display.takeIf { it.startsWith(SystemSkin.MagicOS.label, ignoreCase = true) }
        return if (magic != null) {
            DeviceProfile(VendorFamily.Honor, SystemSkin.MagicOS, magic, parseMajor(magic))
        } else {
            DeviceProfile(VendorFamily.Honor)
        }
    }

    private fun resolveVivo(display: String, prop: (String) -> String?): DeviceProfile {
        val label = SystemSkin.OriginOS.label
        val origin = prop("ro.vivo.os.build.display.id")?.takeIf { it.startsWith(label, ignoreCase = true) }
            ?: display.takeIf { it.startsWith(label, ignoreCase = true) }
            ?: return DeviceProfile(VendorFamily.Vivo)
        val major = if (origin.contains("$label Ocean", ignoreCase = true)) 2 else parseMajor(origin)
        return DeviceProfile(VendorFamily.Vivo, SystemSkin.OriginOS, origin, major)
    }

    private fun resolveSamsung(prop: (String) -> String?): DeviceProfile {
        val raw = prop("ro.build.version.oneui") ?: return DeviceProfile(VendorFamily.Samsung)
        val code = raw.toIntOrNull() ?: return DeviceProfile(VendorFamily.Samsung)
        if (code < 10_000) return DeviceProfile(VendorFamily.Samsung)
        val major = code / 10_000
        val minor = (code % 10_000) / 100
        return DeviceProfile(VendorFamily.Samsung, SystemSkin.OneUI, "$major.$minor", major)
    }

    private fun resolveHuawei(prop: (String) -> String?): DeviceProfile {
        val harmony = prop("hw_sc.build.platform.version")
        if (harmony != null) {
            return DeviceProfile(VendorFamily.Huawei, SystemSkin.HarmonyOS, harmony, parseMajor(harmony))
        }
        val emui = prop("ro.build.version.emui")
        if (emui != null) {
            return DeviceProfile(VendorFamily.Huawei, SystemSkin.EMUI, emui, parseMajor(emui))
        }
        return DeviceProfile(VendorFamily.Huawei)
    }

    internal fun parseMajor(version: String): Int? {
        val m = MAJOR_REGEX.find(version) ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    private fun matchWholeWord(value: String?): VendorFamily? {
        val normalized = value?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val tokens = normalized.split(WORD_SEP)
        return VendorFamily.entries.firstOrNull { fam -> fam.names.any { it in tokens } }
    }

    private val WORD_SEP = Regex("[^a-z0-9]+")
    private val MAJOR_REGEX = Regex("(?:^|[^0-9A-Za-z])(?:[Vv]|OS)?\\s*(\\d{1,2})(?:$|\\.|\\s|_|-)")
}
