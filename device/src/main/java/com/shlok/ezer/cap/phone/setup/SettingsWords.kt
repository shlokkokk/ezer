package com.shlok.ezer.cap.phone.setup

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Resources
import com.shlok.ezer.cap.phone.a11y.SystemPickers

/** What this phone calls the rows of its settings, in its own language. Null where it does not say. */
class SettingsWords private constructor(
    val buildNumber: String?,
    val usbDebugging: String?,
    val wirelessDebugging: String?,
    val pairingCode: String?,
) {
    companion object {
        fun of(context: Context): SettingsWords? = runCatching {
            val settings = SystemPickers.settingsPackage(context.packageManager) ?: return null
            val words = context.packageManager.getResourcesForApplication(settings)
            SettingsWords(
                buildNumber = words.word(settings, "build_number"),
                usbDebugging = words.word(settings, "enable_adb"),
                wirelessDebugging = words.word(settings, "enable_adb_wireless"),
                pairingCode = words.word(settings, "adb_pair_method_code_title"),
            )
        }.getOrNull()

        @SuppressLint("DiscouragedApi")
        private fun Resources.word(settings: String, name: String): String? = runCatching {
            getIdentifier(name, "string", settings).takeIf { it != 0 }?.let(::getString)?.trim()?.takeIf(String::isNotEmpty)
        }.getOrNull()
    }
}
