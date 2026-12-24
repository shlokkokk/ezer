package com.shlok.ezer.i18n

import com.shlok.ezer.core.translate.EnglishLine
import com.shlok.ezer.core.translate.LanguagePack
import com.shlok.ezer.core.translate.PackLine
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LanguagePacksTest {
    @get:Rule val folder = TemporaryFolder()
    private val send = EnglishLine("chat.send", "Send")
    private var reads = 0
    private var shipped = emptyMap<String, () -> String>()

    private fun packs(version: String = "1") = LanguagePacks(File(folder.root, "packs"), File(folder.root, "checked"), version, shipped) { reads++; listOf(send) }
    private fun pack(tag: String, text: String = "भेजें") = LanguagePack(tag, "test", mapOf("chat.send" to PackLine(send.state, text)))

    @Test fun whatWasCheckedIsReadQuicklyUntilTheAppOrThePackChanges() {
        packs().save(pack("hi"))
        assertNull(packs().quick("hi"))
        assertEquals(mapOf("chat.send" to "भेजें"), packs().check("hi"))
        reads = 0
        assertEquals(mapOf("chat.send" to "भेजें"), packs().quick("hi"))
        assertEquals("the English texts are not needed for that", 0, reads)
        assertNull(packs("2").quick("hi"))
        packs().save(pack("hi", "भेज दें"))
        assertNull(packs().quick("hi"))
    }

    @Test fun aBrokenCopyIsMadeAgain() {
        packs().run { save(pack("hi")); check("hi") }
        File(folder.root, "checked/hi.bin").run { writeBytes(readBytes().dropLast(4).toByteArray()) }
        assertNull(packs().quick("hi"))
        assertTrue(packs().check("hi")!!.isNotEmpty())
    }

    @Test fun theNearestPackIsUsed() {
        val packs = packs().apply { listOf("hi", "pt-BR", "zh-Hant", "id").forEach { save(pack(it)) } }
        fun of(tag: String) = packs.tagFor(Locale.forLanguageTag(tag))
        assertEquals("hi", of("hi-IN"))
        assertEquals("pt-BR", of("pt-PT"))
        assertEquals("zh-Hant", of("zh-Hant-TW"))
        assertNull(of("zh-Hans-CN"))
        assertEquals("id", of("in-ID"))
        assertNull(of("en-IN"))
        assertNull(of("fr"))
    }

    @Test fun theOwnPackGoesBeforeTheOneOfTheApp() {
        shipped = mapOf("hi" to { pack("hi", "a").write() })
        val packs = packs()
        assertEquals(listOf("hi"), packs.installed.value)
        assertEquals(mapOf("chat.send" to "a"), packs.check("hi"))
        assertEquals(false, packs.isOwn("hi"))
        packs.save(pack("hi", "b"))
        assertNull(packs.quick("hi"))
        assertEquals(mapOf("chat.send" to "b"), packs.check("hi"))
        packs.delete("hi")
        assertEquals(listOf("hi"), packs.installed.value)
        assertEquals(mapOf("chat.send" to "a"), packs.check("hi"))
    }

    @Test fun deletedPacksLeaveNothing() {
        val packs = packs().apply { save(pack("hi")); check("hi"); delete("hi") }
        assertTrue(packs.installed.value.isEmpty())
        assertNull(packs.check("hi"))
        assertTrue(folder.root.walk().none { it.isFile })
    }

    @Test fun aNameThatIsNoLanguageNeverBecomesAPath() {
        listOf("../x", "", "en", "x/y").forEach { assertThrows(it, IllegalArgumentException::class.java) { packs().read(it) } }
        File(folder.root, "packs").mkdirs()
        listOf("en.json", "..json", "notes.txt", "HI.json").forEach { File(folder.root, "packs/$it").writeText("{}") }
        assertTrue(packs().installed.value.isEmpty())
    }
}
