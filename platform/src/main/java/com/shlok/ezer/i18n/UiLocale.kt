package com.shlok.ezer.i18n

import com.shlok.ezer.strings.Strings
import java.util.Locale

/** The language the texts are in, for dates, numbers and sorting. */
fun uiLocale(): Locale = Strings.current.locale
