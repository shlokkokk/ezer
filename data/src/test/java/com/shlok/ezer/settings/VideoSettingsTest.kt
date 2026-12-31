package com.shlok.ezer.settings

import com.shlok.ezer.core.engine.model.VideoBackends
import com.shlok.ezer.platform.MemoryPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VideoSettingsTest {
    private val OpenAiVideos = VideoBackends.of("openai-videos")!!
    @get:Rule val tmp = TemporaryFolder()

    private val reverse = object : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain.reversedArray()
        override fun decrypt(data: ByteArray) = data.reversedArray()
    }

    @Test fun choosingAServiceAndModelTurnsVideoOn() {
        val settings = VideoSettings(MemoryPrefs())
        assertFalse(settings.state.value.active)
        assertEquals(VideoSelection.None, VideoProviders.resolve(settings.state.value.choice, emptyList()))
        settings.setChoice(VideoChoice("p1", "", "openai-videos"))
        assertFalse(settings.state.value.active)
        settings.setChoice(VideoChoice("p1", "sora-2", "openai-videos"))
        assertTrue(settings.state.value.active)
        settings.setChoice(null)
        assertFalse(settings.state.value.active)
    }

    @Test fun oldSettingsWithTheSwitchOffKeepTheirChoice() {
        val prefs = MemoryPrefs()
        prefs.edit().putString(
            "video_settings",
            """{"enabled":false,"maxPerTask":3,"durationSec":8,"providerId":"p1","model":"m","protocol":"openai-videos"}""",
        ).apply()
        val state = VideoSettings(prefs).state.value
        assertEquals(VideoChoice("p1", "m", "openai-videos"), state.choice)
        assertTrue(state.active)
    }

    @Test fun addedServiceIsSelectedAndSurvivesARestartWithItsKeyEncrypted() {
        val prefs = MemoryPrefs()
        val settings = VideoSettings(prefs, reverse)
        val s = settings.addService("Relay", "https://relay.test/v1", "sk-vid", OpenAiVideos.id, "sora-2")
        assertEquals(VideoChoice(s.id, "sora-2", OpenAiVideos.id), settings.state.value.choice)
        assertFalse(prefs.getString("video_service_keys", "")!!.contains("sk-vid"))

        val restarted = VideoSettings(prefs, reverse)
        assertEquals(listOf(s), restarted.state.value.services)
        assertEquals("sk-vid", restarted.serviceKey(s.id))

        restarted.removeService(s.id)
        assertTrue(restarted.state.value.services.isEmpty())
        assertNull(restarted.state.value.choice)
        assertNull(restarted.serviceKey(s.id))
    }

    @Test fun addedServiceBuildsAVideoModelWithoutBeingAProvider() {
        val store = ProviderStore(tmp.root, AesGcmKeyCipher { error("No credentials in this fixture") })
        val settings = VideoSettings(MemoryPrefs(), reverse)
        settings.addService("Relay", "https://relay.test/v1", "k", OpenAiVideos.id, "sora-2")
        assertEquals("sora-2", store.videoModel(settings.state.value.choice, settings)?.name)
        assertTrue(store.providers.value.isEmpty())
    }

    @Test fun badJsonFallsBackToDefaults() {
        val prefs = MemoryPrefs()
        prefs.edit().putString("video_settings", "{not json").apply()
        assertEquals(VideoSettingsState(), VideoSettings(prefs).state.value)
    }

    @Test fun anUnknownProtocolIsKeptButNeverResolves() {
        val prefs = MemoryPrefs()
        prefs.edit().putString("video_settings", """{"providerId":"p1","model":"m","protocol":"later-protocol"}""").apply()
        val state = VideoSettings(prefs).state.value
        assertEquals(VideoChoice("p1", "m", "later-protocol"), state.choice)
        val openAi = Provider("p1", "OpenAI", ProviderConfig.Kind.OpenAiCompat, "https://api.openai.com/v1")
        assertEquals(
            VideoSelection.Stale(VideoSelection.Reason.NoLongerCompatible),
            VideoProviders.resolve(state.choice, listOf(openAi)),
        )
    }

    @Test fun aChoiceWithoutProviderOrProtocolIsDropped() {
        val prefs = MemoryPrefs()
        prefs.edit().putString("video_settings", """{"model":"m","protocol":"openai-videos"}""").apply()
        assertNull(VideoSettings(prefs).state.value.choice)
    }
}
