package com.shlok.ezer.calls

import android.content.Context
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager

/**
 * The country whose numbers are written without a country code on this phone, as told by the SIM and else by the network.
 * The language is no hint: English is the usual language on phones in many countries.
 */
internal class HomeNumbers(
    private val country: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val toInternational: (number: String, country: String) -> String?,
) {
    private class Known(val country: String?, val atMs: Long)

    @Volatile private var known: Known? = null

    /** The SIM can be missing at first or be changed, and reading a contact list asks for every number. */
    private fun home(): String? {
        val now = clock()
        known?.takeIf { it.country != null && now - it.atMs in 0 until KEEP_MS }?.let { return it.country }
        val found = runCatching(country).getOrNull()?.trim()?.uppercase(java.util.Locale.ROOT)?.takeIf { it.length == 2 }
        known = Known(found, now)
        return found
    }

    /** Whether the phone is known to be at home outside China, whose numbers [CallPolicy] matches by itself. */
    val elsewhere: Boolean get() = home().let { it != null && it != "CN" }

    fun international(number: String): String? =
        home()?.let { c -> runCatching { toInternational(number, c) }.getOrNull() }?.takeIf { it.startsWith("+") }

    companion object {
        private const val KEEP_MS = 60_000L

        fun of(context: Context): HomeNumbers {
            val phone = context.applicationContext.getSystemService(TelephonyManager::class.java)
            return HomeNumbers({ phone?.simCountryIso?.takeIf(String::isNotBlank) ?: phone?.networkCountryIso }, toInternational = PhoneNumberUtils::formatNumberToE164)
        }
    }
}
