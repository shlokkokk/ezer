package com.shlok.ezer.settings

import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.platform.MemoryPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageModelSettingsTest {
    @get:Rule val tmp = TemporaryFolder()

    
    private val reverse = object : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain.reversedArray()
        override fun decrypt(data: ByteArray) = data.reversedArray()
    }

    @Test fun choosingAServiceAndModelTurnsImagesOn() {
        val settings = ImageModelSettings(MemoryPrefs())
        assertFalse(settings.state.value.active)
        settings.setChoice(ImageChoice("p1", "", ImageProtocol.OpenAiImages))
        assertFalse(settings.state.value.active)
        settings.setChoice(ImageChoice("p1", "gpt-image-1", ImageProtocol.OpenAiImages))
        assertTrue(settings.state.value.active)
        settings.setChoice(null)
        assertFalse(settings.state.value.active)
    }

    @Test fun oldSettingsWithTheSwitchOffKeepTheirChoice() {
        val prefs = MemoryPrefs()
        prefs.edit().putString(
            "image_settings",
            """{"enabled":false,"maxPerTask":3,"supportsEdit":false,"providerId":"p1","model":"m","protocol":"openai-images"}""",
        ).commit()
        val state = ImageModelSettings(prefs).state.value
        assertEquals(ImageChoice("p1", "m", ImageProtocol.OpenAiImages), state.choice)
        assertTrue(state.active)
    }

    
    private fun oldService(prefs: MemoryPrefs, id: String, protocol: ImageProtocol, model: String, key: String) {
        prefs.edit().putString("image_settings",
            """{"providerId":"$id","model":"$model","protocol":"${protocol.wire}","services":[{"id":"$id","name":"Relay","baseUrl":"https://relay.test/v1","protocol":"${protocol.wire}"}]}""",
        ).commit()
        MediaServiceKeys(prefs, "image_service_keys", reverse).set(id, key)
    }

    @Test fun oldAddedServiceIsReadWithItsKeyAndCanBeRemoved() {
        val prefs = MemoryPrefs()
        oldService(prefs, "image-service-1", ImageProtocol.GeminiImage, "img-1", " sk-abc ")
        assertFalse(prefs.getString("image_service_keys", "")!!.contains("sk-abc"))

        val settings = ImageModelSettings(prefs, reverse)
        val s = ImageService("image-service-1", "Relay", "https://relay.test/v1", ImageProtocol.GeminiImage)
        assertEquals(listOf(s), settings.state.value.services)
        assertEquals(ImageChoice(s.id, "img-1", ImageProtocol.GeminiImage), settings.state.value.choice)
        assertEquals("sk-abc", settings.serviceKey(s.id))

        settings.removeService(s.id)
        assertTrue(settings.state.value.services.isEmpty())
        assertNull(settings.state.value.choice)
        assertNull(settings.serviceKey(s.id))
    }

    @Test fun badJsonFallsBackToDefaults() {
        val prefs = MemoryPrefs()
        prefs.edit().putString("image_settings", "not json").commit()
        assertNull(ImageModelSettings(prefs).state.value.choice)
    }

    @Test fun capabilitiesFollowTheProtocolAndAlwaysAllowEdits() {
        val settings = ImageModelSettings(MemoryPrefs())
        assertNull(settings.capabilities())
        settings.setChoice(ImageChoice("p", "gpt-image-1", ImageProtocol.OpenAiImages))
        val openAi = settings.capabilities()!!
        assertTrue(openAi.supportsEdit)
        assertTrue(ImageAspect.Portrait in openAi.aspects)
        assertFalse(ImageAspect.Tall in openAi.aspects)
        settings.setChoice(ImageChoice("p", "gemini-x-image", ImageProtocol.GeminiImage))
        assertTrue(settings.capabilities()!!.supportsEdit)
        assertTrue(ImageAspect.Wide in settings.capabilities()!!.aspects)
    }

    @Test fun onlyProvidersThatCanMakePicturesBuildAnImageModel() {
        val store = ProviderStore(tmp.root, AesGcmKeyCipher { error("No credentials in this fixture") })
        val compat = store.connect("Mixed", ProviderConfig.Kind.OpenAiCompat, "https://example.test/v1", null, listOf(ListedModel("image-model")))
        val anthropic = store.connect("Claude", ProviderConfig.Kind.Anthropic, "https://anthropic.test", null, listOf(ListedModel("c")))
        assertTrue(compat.canGenerateImages())
        assertFalse(anthropic.canGenerateImages())
        assertEquals(ImageProtocol.OpenAiImages, compat.imageProtocol())
        val deepSeek = store.connect("DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com", null, listOf(ListedModel("deepseek-chat")))
        val gemini = store.connect("Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com", null, listOf(ListedModel("g")))
        assertFalse(deepSeek.canGenerateImages())
        assertTrue(gemini.canGenerateImages())
        assertEquals(ImageProtocol.GeminiImage, gemini.imageProtocol())

        val settings = ImageModelSettings(MemoryPrefs())
        settings.setChoice(ImageChoice(compat.id, "image-model", ImageProtocol.OpenAiImages))
        val caps = settings.capabilities()!!
        assertEquals("image-model", store.imageModel(ImageChoice(compat.id, "image-model", ImageProtocol.OpenAiImages), caps)?.name)
        assertEquals("custom", store.imageModel(ImageChoice(compat.id, "custom", ImageProtocol.OpenAiImages), caps)?.name)
        assertNull(store.imageModel(ImageChoice(anthropic.id, "c", ImageProtocol.OpenAiImages), caps))
    }

    @Test fun oldAddedServiceBuildsAnImageModelWithoutBeingAProvider() {
        val store = ProviderStore(tmp.root, AesGcmKeyCipher { error("No credentials in this fixture") })
        val prefs = MemoryPrefs()
        oldService(prefs, "image-service-1", ImageProtocol.OpenAiImages, "flux", "k")
        val settings = ImageModelSettings(prefs, reverse)
        val model = store.imageModel(settings.state.value.choice!!, settings.capabilities()!!, settings)
        assertEquals("flux", model?.name)
        assertTrue(store.providers.value.isEmpty())
    }

    private fun image(provider: String, model: String) = ImageChoice(provider, model, ImageProtocol.OpenAiImages)

    @Test fun backupsAreKeptInOrderWithoutTheChoiceOrTheSameModelTwice() {
        val prefs = MemoryPrefs()
        val settings = ImageModelSettings(prefs)
        settings.setChoice(image("a", "one"))
        settings.setBackups(listOf(image("a", " one "), image("b", "two"), image("b", "two"), image("c", ""), image("a", "three"), image("d", "four"), image("e", "five")))
        val expected = listOf(image("b", "two"), image("a", "three"), image("d", "four"))
        assertEquals(expected, settings.state.value.backups)
        assertEquals(expected, ImageModelSettings(prefs).state.value.backups)
    }

    @Test fun aBackupThatBecomesTheChoiceIsNoBackupAnyMore() {
        val settings = ImageModelSettings(MemoryPrefs())
        settings.setChoice(image("a", "one"))
        settings.setBackups(listOf(image("b", "two"), image("c", "three")))
        settings.setChoice(image("b", "two"))
        assertEquals(listOf(image("c", "three")), settings.state.value.backups)
        settings.setChoice(null)
        assertTrue(settings.state.value.backups.isEmpty())
    }

    @Test fun oldSettingsHaveNoBackupsAndABrokenBackupIsDroppedAlone() {
        val prefs = MemoryPrefs()
        prefs.edit().putString("image_settings", """{"providerId":"a","model":"m","protocol":"openai-images","backups":[7,{"providerId":"b"},{"providerId":"c","model":"x","protocol":"openai-images"}]}""").commit()
        assertEquals(listOf(image("c", "x")), ImageModelSettings(prefs).state.value.backups)
    }

    @Test fun videosHaveBackupsToo() {
        val prefs = MemoryPrefs()
        val settings = VideoSettings(prefs)
        val main = VideoChoice("a", "one", "x"); val backup = VideoChoice("b", "two", "y")
        settings.setChoice(main)
        settings.setBackups(listOf(main, backup, backup))
        assertEquals(listOf(backup), VideoSettings(prefs).state.value.backups)
        settings.removeService("b")
        assertTrue(settings.state.value.backups.isEmpty())
    }
}
