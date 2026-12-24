package com.shlok.ezer.settings.ui.language

import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import java.io.InputStream
import java.util.Locale

/** The name of a language in that language, so everyone finds their own. Null follows the phone. */
internal fun languageName(tag: String?): String {
    val locale = Locale.forLanguageTag(tag ?: return S.settings.languageSystem)
    return locale.getDisplayName(locale).ifEmpty { tag }.replaceFirstChar { it.titlecase(locale) }
}

/** The name in the language of the page, or null when that is the same language. */
internal fun languageHint(tag: String, ui: Locale): String? {
    val locale = Locale.forLanguageTag(tag)
    if (locale.language == ui.language) return null
    return locale.getDisplayName(ui).replaceFirstChar { it.titlecase(ui) }
}

/** Every language the phone knows the name of, once, without English and those that are there already. */
internal fun languagesToAdd(codes: List<String>, installed: List<String>): List<String> =
    codes.map(AppLanguage::modernCode).distinct()
        .filter { it.length in 2..3 && it != "en" && it != "und" && it !in installed && !Locale.forLanguageTag(it).displayLanguage.equals(it, ignoreCase = true) }
        .sortedBy { languageName(it).lowercase() }

internal fun matches(tag: String, query: String, ui: Locale): Boolean {
    val q = query.trim()
    return q.isEmpty() || tag.equals(q, ignoreCase = true) || listOf(languageName(tag), languageHint(tag, ui).orEmpty(), Locale.forLanguageTag(tag).getDisplayName(Locale.ENGLISH)).any { it.contains(q, ignoreCase = true) }
}

/** An estimate is not exact, so it does not look exact: 123,456 is 120,000. */
internal fun roughly(tokens: Int): Int {
    var unit = 1
    while (tokens / unit >= 100) unit *= 10
    return (tokens + unit / 2) / unit * unit
}

/** Reads at most [most] bytes, however long the file says it is. */
internal fun InputStream.readNBytesUpTo(most: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val part = ByteArray(16 * 1024)
    while (out.size() < most) {
        val n = read(part, 0, minOf(part.size, most - out.size()))
        if (n < 0) break
        out.write(part, 0, n)
    }
    return out.toByteArray()
}
