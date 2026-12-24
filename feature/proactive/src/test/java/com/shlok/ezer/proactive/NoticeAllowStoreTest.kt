package com.shlok.ezer.proactive

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeAllowStoreTest {
    private fun tempFile() = File(Files.createTempDirectory("allow").toFile(), "proactive-allow.json")

    @Test fun emptyByDefault() = assertEquals(emptySet<String>(), NoticeAllowStore(tempFile()).current())

    @Test fun roundTrip() {
        val f = tempFile()
        val store = NoticeAllowStore(f)
        store.setAllowed("com.tencent.mm", true)
        store.setAllowed("com.example", true)
        store.setAllowed("com.example", false)
        assertEquals(setOf("com.tencent.mm"), store.state.value)
        assertEquals(setOf("com.tencent.mm"), NoticeAllowStore(f).current())
        assertEquals(false, File(f.parentFile, f.name + ".tmp").exists())
    }

    @Test fun unreadableFileReadsAsEmptyAndSaysSo() {
        val f = tempFile()
        f.parentFile.mkdirs()
        assertEquals(true, NoticeAllowStore(f).readable)
        for (bad in listOf("{not json", "", """{"version":2,"allowed":["a"]}""")) {
            f.writeText(bad)
            val store = NoticeAllowStore(f)
            assertEquals(bad, emptySet<String>(), store.current())
            assertEquals(bad, false, store.readable)
        }
        f.writeText("""{"version":1,"allowed":[]}""")
        assertEquals(true, NoticeAllowStore(f).readable)
        f.writeText("{not json")
        val store = NoticeAllowStore(f)
        store.setAllowed("com.example", true)
        assertEquals(true, store.readable)
        assertEquals(setOf("com.example"), NoticeAllowStore(f).current())
        assertEquals(true, NoticeAllowStore(f).readable)
    }

    private class Revokes(override var allowRevoked: Set<String> = emptySet()) : AllowRevokes

    
    private fun breakWrites(f: File) = File(f.parentFile, f.name + ".tmp").mkdir()
    private fun mendWrites(f: File) = File(f.parentFile, f.name + ".tmp").delete()

    @Test fun failedRemovalStillStopsReadingAndIsReported() {
        val f = tempFile()
        val store = NoticeAllowStore(f)
        assertTrue(store.setAllowed("com.chat", true))
        assertTrue(store.setAllowed("com.other", true))
        breakWrites(f)
        assertFalse(store.setAllowed("com.chat", false))
        assertEquals(setOf("com.other"), store.current())
        assertEquals(setOf("com.chat", "com.other"), NoticeAllowStore(f).current())
        mendWrites(f)
        assertTrue(store.setAllowed("com.chat", false))
        assertEquals(setOf("com.other"), NoticeAllowStore(f).current())
    }

    @Test fun failedGrantIsNotApplied() {
        val f = tempFile()
        val store = NoticeAllowStore(f)
        assertTrue(store.setAllowed("com.other", true))
        breakWrites(f)
        assertFalse(store.setAllowed("com.chat", true))
        assertEquals(setOf("com.other"), store.current())
        assertEquals(setOf("com.other"), NoticeAllowStore(f).current())
    }

    @Test fun unchangedListNeedsNoWrite() {
        val f = tempFile()
        val store = NoticeAllowStore(f)
        assertTrue(store.setAllowed("com.chat", true))
        assertTrue(store.setAllowed("com.other", true))
        breakWrites(f)
        assertTrue(store.setAllowed("com.chat", true))
        assertTrue(store.setAllowed("com.none", false))
        assertFalse(store.dirty)
        assertFalse(store.setAllowed("com.other", false))
        assertTrue(store.dirty)
        assertTrue(store.setAllowed("com.chat", true))
        assertEquals(setOf("com.chat"), store.current())
        assertTrue(store.dirty)
        mendWrites(f)
        assertTrue(store.setAllowed("com.chat", true))
        assertFalse(store.dirty)
        assertEquals(setOf("com.chat"), NoticeAllowStore(f).current())
    }

    @Test fun unsavedRemovalSurvivesARestart() {
        val f = tempFile()
        val revokes = Revokes()
        val store = NoticeAllowStore(f)
        assertTrue(AllowEdits.set(store, revokes, "com.chat", true))
        assertTrue(AllowEdits.set(store, revokes, "com.other", true))
        assertTrue(revokes.allowRevoked.isEmpty())
        breakWrites(f)
        assertFalse(AllowEdits.set(store, revokes, "com.chat", false))
        assertEquals(setOf("com.chat"), revokes.allowRevoked)

        val second = NoticeAllowStore(f)
        assertEquals(setOf("com.chat", "com.other"), second.current())
        AllowEdits.replay(second, revokes)
        assertEquals(setOf("com.other"), second.current())
        assertEquals(setOf("com.chat"), revokes.allowRevoked)
        assertTrue(second.dirty)

        mendWrites(f)
        val third = NoticeAllowStore(f)
        AllowEdits.replay(third, revokes)
        assertEquals(setOf("com.other"), third.current())
        assertEquals(setOf("com.other"), NoticeAllowStore(f).current())
        assertTrue(revokes.allowRevoked.isEmpty())
    }

    @Test fun grantingAgainClearsTheUnsavedRemoval() {
        val f = tempFile()
        val revokes = Revokes()
        val store = NoticeAllowStore(f)
        AllowEdits.set(store, revokes, "com.chat", true)
        breakWrites(f)
        assertFalse(AllowEdits.set(store, revokes, "com.chat", false))
        assertFalse(AllowEdits.set(store, revokes, "com.chat", true))
        assertEquals(emptySet<String>(), store.current())
        assertEquals(setOf("com.chat"), revokes.allowRevoked)
        mendWrites(f)
        assertTrue(AllowEdits.set(store, revokes, "com.chat", true))
        assertEquals(setOf("com.chat"), store.current())
        assertTrue(revokes.allowRevoked.isEmpty())
        val next = NoticeAllowStore(f)
        AllowEdits.replay(next, revokes)
        assertEquals(setOf("com.chat"), next.current())
    }
}
