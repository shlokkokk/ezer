package com.shlok.ezer.voice.ui

import com.shlok.ezer.voice.model.MemoryVoiceCatalogBackend
import com.shlok.ezer.voice.model.VoiceAccount
import com.shlok.ezer.voice.model.VoiceAccountManager
import com.shlok.ezer.voice.model.VoiceCatalogStore
import com.shlok.ezer.voice.model.VoiceCredentialStore
import com.shlok.ezer.voice.model.VoiceCredentials
import com.shlok.ezer.voice.model.testCredentialStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnedVoiceAccountSaveTest {
    private val names = listOf("realtime voice", "Example Corp Token Plan", "my voice/v1", "voice😀", "x".repeat(300), "my-live")

    @Test fun `any account name saves its key and app id and reads them back`() {
        val store = testCredentialStore()
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        val manager = VoiceAccountManager(catalog, store)
        names.forEach { name ->
            val service = ownedVoiceService(name)
            manager.saveVoiceAccount(service, VoiceCredentials(apiKey = "k-$name", appId = "123456789"))
            val secretId = (service.account as VoiceAccount.VoiceOwned).secretId
            assertTrue(secretId, VoiceCredentialStore.validSecretId(secretId))
            assertEquals(name.trim(), catalog.state.value.services.single { it.id == service.id }.name)
            val read = store.read(secretId)!!
            assertEquals("k-$name", read.apiKey)
            assertEquals("123456789", read.appId)
        }
    }

    @Test fun `names that were already valid keep their credential id, others never collide`() {
        assertEquals("my-live", (ownedVoiceService(" my-live ").account as VoiceAccount.VoiceOwned).secretId)
        val ids = (names + listOf("realtime voice 2", "my voice_v1", "my_voice/v1")).map {
            (ownedVoiceService(it).account as VoiceAccount.VoiceOwned).secretId
        }
        assertEquals(ids.size, ids.toSet().size)
    }
}
