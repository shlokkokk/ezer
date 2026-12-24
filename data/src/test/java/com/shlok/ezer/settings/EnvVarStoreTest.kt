package com.shlok.ezer.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EnvVarStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private var broken = false
    private val cipher = object : KeyCipher {
        override fun encrypt(plain: ByteArray) = if (broken) error("key store busy") else plain.reversedArray()
        override fun decrypt(data: ByteArray) = if (broken) error("key store busy") else data.reversedArray()
    }
    private val plain get() = File(tmp.root, "env-vars.json")

    private fun open() = EnvVarStore(tmp.root, cipher)

    @Test fun valuesOfOlderVersionsAreLockedAndThePlainFileGoes() {
        plain.writeText("""{"TOKEN":"abc123","EMPTY":"","ODD":"a=\\"b\\"\\n"}""")
        val want = mapOf("TOKEN" to "abc123", "EMPTY" to "", "ODD" to "a=\"b\"\n")
        assertEquals(want, open().all())
        assertFalse(plain.exists())
        assertEquals(want, open().all())
        tmp.root.listFiles()!!.forEach { assertFalse(it.name, "abc123" in it.readText()) }
    }

    @Test fun thePlainFileStaysUntilTheValuesAreSafelyLocked() {
        plain.writeText("""{"TOKEN":"abc123"}""")
        broken = true
        assertEquals("abc123", open().all()["TOKEN"])
        assertTrue(plain.exists())
        broken = false
        assertEquals("abc123", open().all()["TOKEN"])
        assertFalse(plain.exists())
    }

    @Test fun aLeftoverPlainFileDoesNotBringOldValuesBackAndARestoredOneDoes() {
        open().set("TOKEN", "new")
        plain.writeText("""{"TOKEN":"old"}""")
        plain.setLastModified(System.currentTimeMillis() - 60_000)
        assertEquals("new", open().all()["TOKEN"])
        assertFalse(plain.exists())
        plain.writeText("""{"TOKEN":"from the backup"}""")
        plain.setLastModified(System.currentTimeMillis() + 60_000)
        assertEquals("from the backup", open().all()["TOKEN"])
        assertEquals("from the backup", open().all()["TOKEN"])
        assertFalse(plain.exists())
    }

    @Test fun valuesThatCannotBeReadForAWhileComeBackWithoutARestart() {
        open().set("TOKEN", "abc123")
        val s = open()
        broken = true
        assertTrue(s.all().isEmpty())
        broken = false
        assertEquals("abc123", s.all()["TOKEN"])
    }

    @Test fun aLostKeyDoesNotBlockNewValues() {
        File(tmp.root, "env-vars.bin").writeText("locked with a key that is gone")
        open().set("TOKEN", "new")
        assertEquals(mapOf("TOKEN" to "new"), open().all())
    }

    @Test fun roundtripPersists() {
        val s = open()
        s.set("EZER_TRANSLATE_BASE", "https://x/chat/completions")
        val s2 = open()
        assertEquals("https://x/chat/completions", s2.all()["EZER_TRANSLATE_BASE"])
    }

    @Test fun removeAndClear() {
        val s = open()
        s.set("A", "1")
        s.set("B", "2")
        s.remove("A")
        assertFalse(s.all().containsKey("A"))
        assertTrue(s.all().containsKey("B"))
        s.clear()
        assertTrue(s.all().isEmpty())
    }

    @Test fun emptyValueRemovesKey() {
        val s = open()
        s.set("A", "1")
        s.set("A", "")
        assertFalse(s.all().containsKey("A"))
    }

    @Test fun setWithPreviousKeyRenamesInOneWrite() {
        val s = open()
        s.set("OLD_KEY", "v1")
        s.set("B", "2")

        s.set("NEW_KEY", "v2", previousKey = "OLD_KEY")
        assertEquals(mapOf("NEW_KEY" to "v2", "B" to "2"), open().all())

        s.set("B", "3", previousKey = "NEW_KEY")
        assertEquals(mapOf("B" to "3"), open().all())
    }
}
