package com.shlok.ezer.memory

import com.shlok.ezer.core.engine.memory.ProfileEntry
import com.shlok.ezer.core.engine.memory.ProfileStatus
import com.shlok.ezer.settings.KeyCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileProfileBackendTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun encryptedRoundTripKeepsSupersededHistory() {
        val cipher = object : KeyCipher {
            override fun encrypt(plain: ByteArray) = plain.reversedArray()
            override fun decrypt(data: ByteArray) = data.reversedArray()
        }
        val file = File(tmp.root, "memory/profile.bin")
        val store = FileProfileBackend(file, cipher)
        val rows = listOf(ProfileEntry("1", "user likes quiet hotels.", 1, ProfileStatus.superseded, 2),
            ProfileEntry("2", "user likes hotels with easy transit.", 2, ProfileStatus.active))
        store.write(rows)
        assertFalse(file.readText().contains("user likes"))
        assertEquals(rows, FileProfileBackend(file, cipher).read())
    }

    @Test fun aDamagedFileIsSetAsideAndMemoryGoesOn() {
        val cipher = object : KeyCipher {
            override fun encrypt(plain: ByteArray) = plain
            override fun decrypt(data: ByteArray) = data
        }
        val store = FileProfileBackend(File(tmp.root, "profile.bin").apply { writeText("[{\"id\":") }, cipher)
        assertEquals(emptyList<ProfileEntry>(), store.read())
        val rows = listOf(ProfileEntry("1", "user likes tea.", 1, ProfileStatus.active))
        store.write(rows)
        assertEquals(rows, store.read())
        assertEquals("[{\"id\":", tmp.root.listFiles()!!.single { "corrupt" in it.name }.readText())
    }
}
