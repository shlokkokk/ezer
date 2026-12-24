package com.shlok.ezer.core.translate

/**
 * The forms a language needs to count whole numbers, by the CLDR. `PluralFormsTest` compares the table with the ICU library.
 * Forms that only appear with fractions or from a million on are not asked for, because `other` stands in for them.
 */
object PluralForms {
    private val ONLY_OTHER = "bm bo dz hnj id ig ii in ja jbo jv jw kde kea km ko lkt lo ms my nqo osa sah ses sg su th to tpi wo yo yue zh".split(' ').toSet()
    private val SPECIAL: Map<String, Set<String>> = buildMap {
        fun forms(languages: String, vararg forms: String) = languages.split(' ').forEach { put(it, forms.toSet() + "other") }
        forms("ru uk be pl", "one", "few", "many")
        forms("cs sk lt ro mo hr sr bs sh shi", "one", "few")
        forms("sl dsb hsb", "one", "two", "few")
        forms("gd br gv sgs", "one", "two", "few")
        forms("he iw iu naq sat se sma smi smj smn sms", "one", "two")
        forms("ga mt", "one", "two", "few", "many")
        forms("ar ars cy kw", "zero", "one", "two", "few", "many")
        forms("lv prg ksh lag blo cv", "zero", "one")
    }

    /** Always holds `other`. A language nobody knows counts like English. */
    fun of(languageTag: String): Set<String> {
        val language = languageTag.substringBefore('-').substringBefore('_').lowercase()
        return if (language in ONLY_OTHER) setOf("other") else SPECIAL[language] ?: setOf("one", "other")
    }
}
