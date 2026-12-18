package com.shlok.ezer.voice.model

import com.shlok.ezer.calls.CallVoiceProfile
import com.shlok.ezer.calls.LiveVoiceCredentials
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RealtimeSelectionControllerTest {
    private val customRef = VoiceModelRef("realtime:custom-profile", "custom-model", VoiceCapability.REALTIME)
    private val openAiRef = VoiceModelRef("realtime:openai-profile", "gpt-realtime-test", VoiceCapability.REALTIME)

    private fun migratedCatalog(): VoiceCatalogStore {
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.upsertService(VoiceService("realtime:custom-profile", "Custom", VoiceAccount.VoiceOwned("owned-custom")))
        catalog.upsertModel(
            VoiceModel(
                "realtime:custom-profile",
                "custom-model",
                "Custom profile",
                realtime = RealtimeBinding(RealtimeProtocol.OpenAiRealtime, endpoint = "wss://voice.example/ws", speaker = "speaker_a"),
            ),
        )
        catalog.upsertService(VoiceService("realtime:openai-profile", "OpenAI", VoiceAccount.VoiceOwned("owned-openai")))
        catalog.upsertModel(
            VoiceModel(
                "realtime:openai-profile",
                "gpt-realtime-test",
                "OpenAI profile",
                realtime = RealtimeBinding(
                    RealtimeProtocol.OpenAiRealtime,
                    endpoint = com.shlok.ezer.calls.OpenAiCallProtocol.ENDPOINT,
                    speaker = "alloy",
                ),
            ),
        )
        return catalog
    }

    @Test
    fun `select and current round trip the active realtime ref`() {
        val catalog = migratedCatalog()
        val controller = voiceTestEnvironment(catalog).realtime

        assertNull(controller.current())

        controller.select(customRef)
        assertEquals(customRef, controller.current())

        controller.select(openAiRef)
        assertEquals(openAiRef, controller.current())

        controller.select(null)
        assertNull(controller.current())
    }

    @Test
    fun `profile maps the exact endpoint model and speaker without touching secrets`() {
        val catalog = migratedCatalog()
        val controller = voiceTestEnvironment(catalog).realtime

        val custom = controller.profile(customRef)
        assertEquals("custom-model", custom.id)
        assertEquals("Custom profile", custom.name)
        assertEquals(com.shlok.ezer.calls.CallVoiceProtocol.OPENAI_REALTIME, custom.protocol)
        assertEquals("wss://voice.example/ws", custom.endpoint)
        assertEquals("custom-model", custom.model)
        assertEquals("speaker_a", custom.speaker)
        assertTrue(custom.credentialsConfigured)

        val openAi = controller.profile(openAiRef)
        assertEquals(com.shlok.ezer.calls.CallVoiceProtocol.OPENAI_REALTIME, openAi.protocol)
        assertEquals(com.shlok.ezer.calls.OpenAiCallProtocol.ENDPOINT, openAi.endpoint)
        assertEquals("gpt-realtime-test", openAi.model)
        assertEquals("alloy", openAi.speaker)
    }

    @Test
    fun `blank endpoint and speaker fall back to protocol defaults`() {
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.upsertService(VoiceService("realtime:p", "P", VoiceAccount.VoiceOwned("owned-p")))
        catalog.upsertModel(
            VoiceModel("realtime:p", "m", "M", realtime = RealtimeBinding(RealtimeProtocol.OpenAiRealtime)),
        )
        val controller = voiceTestEnvironment(catalog).realtime

        val profile = controller.profile(VoiceModelRef("realtime:p", "m", VoiceCapability.REALTIME))
        assertEquals(com.shlok.ezer.calls.OpenAiCallProtocol.ENDPOINT, profile.endpoint)
        assertEquals(com.shlok.ezer.calls.OpenAiCallProtocol.VOICE, profile.speaker)
    }

    @Test
    fun `credentials are resolved from the owned account without a profile copy`() {
        val catalog = migratedCatalog()
        val controller = voiceTestEnvironment(catalog).realtime

        val credentials = controller.credentials(customRef)
        assertTrue(credentials.valid)
        assertTrue(controller.credentialsConfigured(customRef))
    }

    @Test
    fun `missing owned credentials read as not configured instead of throwing`() {
        val catalog = migratedCatalog()
        val controller = voiceTestEnvironment(catalog, owned = object : VoiceOwnedAccountSource {
            override fun read(secretId: String): VoiceCredentials? = null
            override fun credentialsConfigured(secretId: String): Boolean = false
            override fun configurationToken(secretId: String): String = ""
        }).realtime

        assertFalse(controller.credentialsConfigured(customRef))
    }

    @Test
    fun `connection tested read and write is scoped to the ref`() {
        val catalog = migratedCatalog()
        val controller = voiceTestEnvironment(catalog).realtime

        assertFalse(controller.connectionTested(customRef))
        assertFalse(controller.connectionTested(openAiRef))

        controller.markConnectionTested(customRef, true)
        assertTrue(controller.connectionTested(customRef))
        assertFalse(controller.connectionTested(openAiRef))

        controller.markConnectionTested(customRef, false)
        assertFalse(controller.connectionTested(customRef))
    }

    @Test
    fun `requireModel rejects a ref without a realtime binding`() {
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.upsertService(VoiceService("realtime:p", "P", VoiceAccount.VoiceOwned("owned-p")))
        catalog.upsertModel(VoiceModel("realtime:p", "stt-only", "STT", stt = SttBinding(SttProtocol.AudioTranscriptions)))
        val controller = voiceTestEnvironment(catalog).realtime

        val error = assertThrows(VoiceModelError.Unsupported::class.java) {
            controller.profile(VoiceModelRef("realtime:p", "stt-only", VoiceCapability.REALTIME))
        }
        assertEquals(VoiceCapability.REALTIME, error.requested)
    }

    @Test
    fun `requireModel rejects a non realtime capability`() {
        val catalog = migratedCatalog()
        val controller = voiceTestEnvironment(catalog).realtime

        val error = assertThrows(VoiceModelError.Unsupported::class.java) {
            controller.profile(customRef.copy(capability = VoiceCapability.STT))
        }
        assertEquals(VoiceCapability.REALTIME, error.requested)
    }

    @Test
    fun `provider without a selection throws an incomplete configuration`() {
        val catalog = migratedCatalog()
        val controller = voiceTestEnvironment(catalog).realtime

        assertThrows(VoiceModelError.IncompleteConfig::class.java) { controller.provider() }
    }

    @Test
    fun `profile and credentialsConfigured resolve display state without decrypting owned secrets`() {
        val catalog = migratedCatalog()
        val owned = DecryptionTrackingOwnedSource()
        val controller = voiceTestEnvironment(catalog, owned = owned).realtime

        val profile = controller.profile(customRef)
        assertTrue(profile.credentialsConfigured)
        assertTrue(controller.credentialsConfigured(customRef))
        assertEquals(0, owned.readCount)

        // Connection-time resolution still decrypts exactly once.
        assertTrue(controller.credentials(customRef).valid)
        assertEquals(1, owned.readCount)
    }

    @Test
    fun `speaker-only edit preserves the connection verification record`() {
        val catalog = migratedCatalog()
        val controller = voiceTestEnvironment(catalog).realtime
        controller.select(customRef)
        controller.markConnectionTested(customRef, true)
        assertTrue(controller.connectionTested(customRef))

        val model = controller.model(customRef)
        catalog.upsertModel(model.copy(realtime = model.realtime!!.copy(speaker = "speaker_b")))

        assertTrue(controller.connectionTested(customRef))
    }

    @Test
    fun `endpoint change invalidates the connection verification record`() {
        val catalog = migratedCatalog()
        val controller = voiceTestEnvironment(catalog).realtime
        controller.select(customRef)
        controller.markConnectionTested(customRef, true)

        val model = controller.model(customRef)
        catalog.upsertModel(model.copy(realtime = model.realtime!!.copy(endpoint = "wss://voice.example/other")))

        assertFalse(controller.connectionTested(customRef))
    }

    @Test
    fun `calls follow the shared selection until given their own model and voice`() {
        val catalog = migratedCatalog()
        val controller = voiceTestEnvironment(catalog).realtime
        controller.select(customRef)
        assertTrue(controller.callFollows)
        assertEquals(customRef, controller.callCurrent())
        assertEquals("speaker_a", controller.callProfile().speaker)

        controller.selectForCalls(customRef, "speaker_b")
        assertFalse(controller.callFollows)
        assertEquals("speaker_b", controller.callProfile().speaker)
        assertEquals("speaker_a", controller.profile(customRef).speaker)

        controller.select(openAiRef)
        assertEquals(customRef, controller.callCurrent())

        controller.selectForCalls(null, "ignored")
        assertTrue(controller.callFollows)
        assertEquals(openAiRef, controller.callCurrent())
        assertEquals("", catalog.state.value.selections.callSpeaker)
    }

    @Test
    fun `deleting the call-only model makes calls follow again`() {
        val catalog = migratedCatalog()
        val controller = voiceTestEnvironment(catalog).realtime
        controller.select(customRef)
        controller.selectForCalls(openAiRef, "verse")
        catalog.deleteModel(openAiRef)
        assertTrue(controller.callFollows)
        assertEquals(customRef, controller.callCurrent())
    }

    @Test
    fun `calls cannot pick an unknown model`() {
        val controller = voiceTestEnvironment(migratedCatalog()).realtime
        assertThrows(VoiceModelError::class.java) {
            controller.selectForCalls(VoiceModelRef("nope", "nope", VoiceCapability.REALTIME))
        }
    }
}

/** Counts secret reads so display paths can be pinned to never decrypt. */
private class DecryptionTrackingOwnedSource : VoiceOwnedAccountSource {
    var readCount = 0
        private set

    override fun read(secretId: String): VoiceCredentials {
        readCount++
        return VoiceCredentials(apiKey = "owned-test-key")
    }

    override fun credentialsConfigured(secretId: String): Boolean = true
    override fun configurationToken(secretId: String): String = "ciphertext-revision"

}
