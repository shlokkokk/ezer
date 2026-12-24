package com.shlok.ezer.i18n

import com.shlok.ezer.strings.allEnglishTexts
import com.shlok.ezer.settings.ui.filterLanguages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StringResourcesTest {
    private val en = allEnglishTexts

    @Test
    fun englishIsTheCompleteBase() {
        assertTrue(en.size > 4_000)
        // Joiners such as sentence_sep are meant to be a plain space.
        assertEquals(emptySet<String>(), en.filter { (k, v) -> v.isBlank() && !k.endsWith("_sep") }.keys)
    }

    @Test
    fun englishHasNoChineseLeftOver() {
        val cjk = Regex("[\\u3000-\\u303f\\u4e00-\\u9fff\\uff00-\\uffef]")
        // Language names are shown in their own script.
        assertEquals(setOf("settings.language_japanese"), en.filter { (_, v) -> cjk.containsMatchIn(v) }.keys)
    }

    @Test
    fun onlyLanguagesWithATextPackAreOffered() {
        assertEquals(listOf(AppLanguage.System, AppLanguage.English), filterLanguages(""))
        val packs = AppLanguage.entries.filter { it.hasUiPack && it.tag != null && it != AppLanguage.English }
        val folders = com.shlok.ezer.core.RepoSources().allResDirs().flatMap { res ->
            res.listFiles { f -> f.isDirectory && f.name.startsWith("values-") && f.name != "values-night" }
                .orEmpty().map { it.name }
        }.distinct()
        assertEquals("every locale folder needs a matching text pack", packs.size, folders.size)
    }

    @Test
    fun languageFromTag() {
        val likely = { _: String -> "Latn" }
        fun of(tag: String?) = AppLanguage.fromTag(tag, likely)
        assertEquals(AppLanguage.System, of(null))
        assertEquals(AppLanguage.System, of(""))
        assertEquals(AppLanguage.English, of("zh-Hans"))
        assertEquals(AppLanguage.English, of("zh-Hant"))
        assertEquals(AppLanguage.English, of("en"))
        assertEquals(AppLanguage.English, of("fr-FR"))
        assertEquals(AppLanguage.Arabic, of("ar"))
        assertEquals(AppLanguage.Arabic, of("ar-MA"))
        assertEquals(AppLanguage.Persian, of("fa-IR"))
        assertEquals(AppLanguage.Uyghur, of("ug"))
        assertEquals(AppLanguage.Uyghur, of("ug-CN"))
        assertEquals(AppLanguage.Uyghur, of("ug-Arab-CN"))
        assertEquals(AppLanguage.UyghurLatin, of("ug-Latn"))
        assertEquals(AppLanguage.UyghurLatin, of("ug-Latn-CN"))
        assertEquals(AppLanguage.Vietnamese, of("vi-VN"))
        assertEquals(AppLanguage.Japanese, of("ja-JP"))
        assertEquals(AppLanguage.Portuguese, of("pt-PT"))
        assertEquals(AppLanguage.Portuguese, of("pt-BR"))
        assertEquals(AppLanguage.Spanish, of("es-419"))
        assertEquals(AppLanguage.Indonesian, of("id-ID"))
        assertEquals(AppLanguage.Indonesian, of("in-ID"))
    }

    @Test
    fun eachLanguageHasItsOwnTag() {
        for (l in AppLanguage.entries) assertEquals(l, AppLanguage.fromTag(l.tag) { "Hans" })
    }
}
