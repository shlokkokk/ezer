package com.shlok.ezer.strings

import com.ibm.icu.text.MessageFormat
import com.ibm.icu.util.ULocale
import java.util.Locale
import org.junit.rules.ExternalResource

/** The same library as `android.icu`, which is only an empty shell in unit tests. */
object Icu4jFormatter : MessageFormatter {
    override fun format(pattern: String, args: Map<String, Any>, locale: Locale): String =
        MessageFormat(pattern, ULocale.forLocale(locale)).format(args)
}

/** For tests of code that shows texts with values: `@get:Rule val strings = EnglishStrings()`. */
class EnglishStrings : ExternalResource() {
    private lateinit var before: StringsSnapshot

    override fun before() {
        before = Strings.current
        Strings.use(StringsSnapshot(Locale.ENGLISH, formatter = Icu4jFormatter))
    }

    override fun after() = Strings.use(before)
}
