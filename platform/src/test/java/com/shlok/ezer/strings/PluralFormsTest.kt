package com.shlok.ezer.strings

import com.ibm.icu.text.PluralRules
import com.ibm.icu.util.ULocale
import com.shlok.ezer.core.translate.PluralForms
import org.junit.Assert.assertEquals
import org.junit.Test

class PluralFormsTest {
    /** The table in `:core` has to ask for exactly the forms that whole numbers use. */
    @Test fun theTableIsTheOneOfTheLibrary() {
        val wrong = PluralRules.getAvailableULocales().filter { it.country.isEmpty() && it.language.isNotEmpty() && it.language != "root" }.mapNotNull { locale ->
            val rules = PluralRules.forLocale(locale)
            val real = (0..1_000).map { rules.select(it.toDouble()) }.toSet() + "other"
            "$locale $real, not ${PluralForms.of(locale.toLanguageTag())}".takeIf { real != PluralForms.of(locale.toLanguageTag()) }
        }
        assertEquals("", wrong.joinToString("\n"))
    }
}
