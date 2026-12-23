package com.shlok.ezer.backup

import com.shlok.ezer.settings.PlainData

import com.shlok.ezer.settings.AesGcmKeyCipher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.ProviderException
import javax.crypto.KeyGenerator

class PlainDataTest {
    @get:Rule val tmp = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val legacy = AesGcmKeyCipher { key }
    private val json = """{"templates":[],"runs":[]}""".toByteArray()

    @Test fun codecWritesPlainAndReadsBothOldCiphertextAndPlain() {
        val codec = PlainData.Codec { legacy }
        assertArrayEquals(json, codec.encrypt(json))
        assertArrayEquals(json, codec.decrypt(legacy.encrypt(json)))
        assertArrayEquals(json, codec.decrypt(json))
        assertArrayEquals(json, PlainData.Codec { null }.decrypt(json))
    }

    @Test fun migrationRewritesOldCiphertextAsPlainOnce() {
        val file = File(tmp.root, "memory.bin").apply { writeBytes(legacy.encrypt(json)) }
        assertTrue(PlainData.migrateFile(file, legacy))
        assertEquals(String(json), file.readText())
        assertTrue(PlainData.migrateFile(file, legacy))
        assertEquals(String(json), file.readText())
    }

    @Test fun unavailableProviderLeavesCiphertextForRetry() {
        val encrypted = legacy.encrypt(json)
        val file = tmp.newFile().apply { writeBytes(encrypted) }
        val busy = AesGcmKeyCipher { throw ProviderException("temporarily unavailable") }

        assertThrows(ProviderException::class.java) { PlainData.migrateFile(file, busy) }
        assertArrayEquals(encrypted, file.readBytes())
        assertTrue(PlainData.migrateFile(file, legacy))
        assertArrayEquals(json, file.readBytes())
    }

    @Test fun everyPlainStoreIsStillCoveredByTheInAppBackup() {
        assertTrue(PlainData.FILES.keys.all { it in BackupEngine.ENCRYPTED_FILES })
        val prefsAliases = BackupPrefs.encryptedKeys.values.flatten().map { it.alias }.toSet()
        assertTrue(PlainData.PREFS.values.all { it.second in prefsAliases })
    }
}
