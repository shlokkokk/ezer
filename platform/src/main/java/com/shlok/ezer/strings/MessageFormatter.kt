package com.shlok.ezer.strings

import android.icu.text.MessageFormat
import android.icu.util.ULocale
import java.util.Locale

/** Puts values into a pattern (see `MessagePattern` in `:core`). Behind an interface because `android.icu` does not run in unit tests. */
fun interface MessageFormatter {
    /** Strings go in as they are and are never read as a pattern. Numbers are written the way [locale] does. */
    fun format(pattern: String, args: Map<String, Any>, locale: Locale): String
}

/** Android's ICU. Making a format is slow and one format cannot serve two threads, so each thread keeps the ones it used last. */
internal object IcuFormatter : MessageFormatter {
    private const val KEPT = 100

    private class Kept : LinkedHashMap<Pair<Locale, String>, MessageFormat>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Locale, String>, MessageFormat>?) = size > KEPT
    }

    private val kept = object : ThreadLocal<Kept>() {
        override fun initialValue() = Kept()
    }

    override fun format(pattern: String, args: Map<String, Any>, locale: Locale): String =
        kept.get()!!.getOrPut(locale to pattern) { MessageFormat(pattern, ULocale.forLocale(locale)) }.format(args)
}
