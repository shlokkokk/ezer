package com.shlok.ezer.calls
import com.shlok.ezer.voice.*

import com.shlok.ezer.settings.KeyCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallVoiceProfileStoreTest {
    private class Backend(var value: String? = null) : CallVoiceProfileBackend {
        override fun read(): String? = value
        override fun write(value: String): Boolean { this.value = value; return true }
    }

    private fun store(backend: Backend) = CallVoiceProfileStore(backend, newId = { "profile-new" })
    private fun credentials(key: String) = LiveVoiceCredentials(apiKey = key)

    @Test fun aNewInstallGetsOneEmptyDefaultProfile() {
        val backend = Backend()
        assertTrue(store(backend).ensureDefault("cedar"))
        val reopened = store(backend)
        assertTrue(reopened.load())
        val profile = reopened.state.value.single()
        assertEquals(CallVoiceProfile.DEFAULT_ID, profile.id)
        assertEquals("cedar", profile.speaker)
        assertFalse(profile.credentialsConfigured)
        assertFalse(profile.connectionTested)
    }

    @Test fun theDefaultNeverReplacesOrJoinsSavedProfiles() {
        val backend = Backend()
        store(backend).save(CallVoiceProfile(id = "mine", name = "Mine"), credentials("my-secret"))
        val reopened = store(backend)
        assertTrue(reopened.ensureDefault("cedar"))
        assertEquals(listOf("mine"), reopened.state.value.map { it.id })
        assertEquals("my-secret", reopened.credentials("mine")?.apiKey)
    }

    @Test fun profilesKeepIndependentCredentialsAndConnectionTests() {
        val backend = Backend()
        val store = store(backend)
        val first = store.save(CallVoiceProfile(id = "first", name = "First"), credentials("first-secret"))
        val second = store.save(CallVoiceProfile(id = "second", name = "Second", model = "custom-model"), credentials("second-secret"))

        store.markConnectionTested(first.id, true)
        store.markConnectionTested(second.id, true)
        assertEquals("first-secret", store.credentials(first.id)?.apiKey)
        assertEquals("second-secret", store.credentials(second.id)?.apiKey)

        val renamed = store.save(second.copy(name = "Renamed"))
        assertTrue(renamed.connectionTested)
        assertEquals("second-secret", store.credentials(second.id)?.apiKey)

        val changed = store.save(second.copy(endpoint = "wss://voice.example.com/v2"))
        assertFalse(changed.connectionTested)
        val reopened = store(backend)
        assertTrue(reopened.load())
        assertEquals(2, reopened.state.value.size)
    }

    @Test fun openAiCredentialsStayBoundToTheirProviderAndEndpoint() {
        val backend = Backend()
        val store = store(backend)
        val custom = store.save(CallVoiceProfile(id = "original", name = "Self-hosted", endpoint = "wss://local.example.com"), credentials("custom-test"))
        val openAi = CallVoiceProfile(id = "openai", name = "OpenAI", protocol = CallVoiceProtocol.OPENAI_REALTIME,
            model = OpenAiCallProtocol.MODEL, endpoint = OpenAiCallProtocol.ENDPOINT, speaker = "")
        assertTrue(runCatching { store.save(openAi, LiveVoiceCredentials()) }.isFailure)
        val saved = store.save(openAi, credentials("openai-test"))
        assertEquals("wss://voice.example.com", store.save(saved.copy(endpoint = "wss://voice.example.com")).endpoint)
        val reopened = store(backend)
        assertEquals("wss://local.example.com", reopened.get(custom.id)?.endpoint)
        assertEquals(OpenAiCallProtocol.VOICE, reopened.get(saved.id)?.speaker)
        assertEquals("openai-test", reopened.credentials(saved.id)?.apiKey)
        assertEquals("custom-test", reopened.credentials(custom.id)?.apiKey)
    }

    @Test fun activeProfileCannotBeDeletedAndInvalidEndpointsAreRejected() {
        val store = store(Backend())
        store.save(CallVoiceProfile(id = "active", name = "Active"), credentials("secret"))
        store.save(CallVoiceProfile(id = "other", name = "Other"), credentials("other-secret"))

        assertTrue(runCatching { store.delete("active", "active") }.isFailure)
        store.delete("other", "active")
        assertNull(store.get("other"))
        assertNull(store.credentials("other"))
        assertTrue(runCatching {
            store.save(CallVoiceProfile(id = "bad", name = "Bad", endpoint = "https://voice.example.com"))
        }.isFailure)
        assertEquals(OpenAiCallProtocol.VOICE,
            store.save(CallVoiceProfile(id = "blank-voice", name = "Blank voice", speaker = "")).speaker)
    }

    @Test fun realtimeProfileUsesUserSuppliedModelAndSpeakerIds() {
        val store = store(Backend())
        val saved = store.save(CallVoiceProfile(name = "Realtime", model = "fishaudio/drama-3-int4", speaker = "custom_tts_voice"))
        assertEquals("fishaudio/drama-3-int4", saved.model)
        assertEquals("custom_tts_voice", saved.speaker)
        assertEquals(saved, store.get(saved.id))
    }

    @Test fun unreadableStoreFallsBackWithoutOverwritingEncryptedData() {
        val backend = Backend("not-json")
        val store = store(backend)
        assertFalse(store.load())
        assertNull(store.get(CallVoiceProfile.DEFAULT_ID))
        assertNull(store.credentials(CallVoiceProfile.DEFAULT_ID))
        assertFalse(store.ensureDefault("cedar"))
        assertEquals("not-json", backend.value)
        assertTrue(runCatching {
            store.save(CallVoiceProfile(id = "new", name = "New"), credentials("new-secret"))
        }.isFailure)
        assertEquals("not-json", backend.value)
    }

    @Test fun encryptedStorageIsDecryptedWhenProfilesAreReopened() {
        val cipher = object : KeyCipher {
            override fun encrypt(plain: ByteArray): ByteArray = plain
            override fun decrypt(data: ByteArray): ByteArray = data
        }
        val backend = Backend()
        val store = CallVoiceProfileStore(backend, cipher, newId = { "profile-new" })
        store.save(CallVoiceProfile(id = "secure", name = "Secure"), credentials("secure-secret"))

        val reopened = CallVoiceProfileStore(backend, cipher, newId = { "profile-new" })
        assertTrue(reopened.load())
        assertEquals("secure-secret", reopened.credentials("secure")?.apiKey)
        assertFalse(backend.value!!.contains("secure-secret"))
    }

    @Test fun protocolUsesTheSelectedRealtimeModel() {
        assertEquals("custom-realtime", OpenAiCallProtocol.url(OpenAiCallProtocol.ENDPOINT, "custom-realtime").queryParameter("model"))
    }
}
