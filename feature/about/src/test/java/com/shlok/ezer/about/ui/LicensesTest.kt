package com.shlok.ezer.about.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import com.shlok.ezer.strings.EnglishStrings
import java.io.File

class LicensesTest {
    @get:Rule val strings = EnglishStrings()

    
    private val notices = File(com.shlok.ezer.core.RepoSources().root, "licenses/THIRD_PARTY_NOTICES.md")

    @Test
    fun everyNoticeEntryShown() {
        val headings = notices.readLines().filter { it.startsWith("## ") }.map { it.removePrefix("## ").trim() }
        assertTrue("notices has headings", headings.size >= 16)
        val shown = Licenses.ENTRIES.map { it.name }
        headings.forEach { assertTrue("missing on licenses screen: $it", it in shown) }
        assertEquals("Ezer", shown.first())
    }

    @Test
    fun gplSourceOfferPresent() {
        val byName = Licenses.ENTRIES.associateBy { it.name }
        assertEquals("Apache-2.0", byName.getValue("Ezer").license)
        assertEquals("GPL-2.0-or-later", byName.getValue("PRoot").license)
        assertEquals("LGPL-3.0-or-later", byName.getValue("talloc").license)
        assertEquals("Apache-2.0", byName.getValue("Apache Commons Compress").license)
        listOf("OkHttp", "Okio", "kotlinx.coroutines", "kotlinx.serialization", "Kotlin standard library", "AndroidX (including Jetpack Compose)")
            .forEach { assertEquals(it, "Apache-2.0", byName.getValue(it).license) }
        assertTrue(Licenses.GPL_SOURCE_OFFER.contains("gpl-sources.tar.gz"))
        assertTrue(Licenses.GPL_SOURCE_OFFER.contains("PRoot") && Licenses.GPL_SOURCE_OFFER.contains("talloc"))
        assertTrue(byName.getValue("Alpine Linux").note.contains("gpl-sources.tar.gz"))
        assertEquals("0BSD", byName.getValue("XZ for Java").license)
    }

    
    @Test
    fun notesFollowUiLanguage() {
        val byName = Licenses.ENTRIES.associateBy { it.name }
        assertEquals("Version 1.11.0. https://github.com/Kotlin/kotlinx.coroutines", byName.getValue("kotlinx.coroutines").note)
        assertTrue(byName.getValue("PRoot").note.contains("5.4.0") && byName.getValue("PRoot").note.contains("gpl-sources.tar.gz"))
        assertTrue(Licenses.ENTRIES.none { e -> e.note.any { it in '\u4e00'..'\u9fff' } })
    }

    
    @Test
    fun runtimePackagesListed() {
        val manifest = com.shlok.ezer.core.RepoSources().findAsset("runtime/packages.json")
        val entries = Licenses.runtimePackages(manifest.readText())
        assertTrue(entries.size > 40)
        listOf("busybox", "musl", "python3", "nodejs", "py3-pillow", "py3-pypdf").forEach { n -> assertTrue(n, entries.any { it.name == n }) }
        entries.forEach { assertTrue(it.name, it.license.isNotBlank() && it.note.startsWith("Version ")) }
    }

    /** The versions on the screen are typed by hand, so an update of a library has to update them too. */
    @Test
    fun shownVersionsAreTheOnesWeBuildWith() {
        val versions = File(com.shlok.ezer.core.RepoSources().root, "gradle/libs.versions.toml").readLines()
            .mapNotNull { Regex("""^(\w+) = "([^"]+)"$""").find(it) }.associate { it.groupValues[1] to it.groupValues[2] }
        val shown = Licenses.ENTRIES.associate { it.name to it.note }
        val listed = notices.readText()
        mapOf(
            "kotlin" to "Kotlin standard library", "coroutines" to "kotlinx.coroutines", "serializationJson" to "kotlinx.serialization",
            "okhttp" to "OkHttp", "snakeyamlEngine" to "SnakeYAML Engine", "xz" to "XZ for Java", "zxing" to "ZXing",
            "commonmark" to "commonmark-java", "jsoup" to "jsoup", "haze" to "Haze", "shizuku" to "Shizuku API", "hilt" to "Dagger / Hilt",
            "mlkitTextRecognition" to "ML Kit text recognition", "androidxCore" to "AndroidX (including Jetpack Compose)",
            "navigation3" to "AndroidX (including Jetpack Compose)", "webkit" to "AndroidX (including Jetpack Compose)",
        ).forEach { (key, name) ->
            val version = versions.getValue(key)
            assertTrue("$name should show $version: ${shown[name]}", version in shown.getValue(name))
            assertTrue("$name should list $version in the notices", version in listed.substringAfter("## $name\n").substringBefore("\n## "))
        }
    }
}
