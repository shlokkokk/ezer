package com.shlok.ezer.settings.ui.models

import android.content.Context
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.settings.Ability
import com.shlok.ezer.settings.AesGcmKeyCipher
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.ImageModelSettings
import com.shlok.ezer.settings.ImageProtocol
import com.shlok.ezer.settings.ImageService
import com.shlok.ezer.settings.KeystoreKeyCipher
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.VideoSettings
import com.shlok.ezer.settings.connect
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import javax.crypto.KeyGenerator

@RunWith(AndroidJUnit4::class)
class MediaServiceScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences(FeatureFlags.PREFS, Context.MODE_PRIVATE)
    private val saved = mutableMapOf<String, String?>()
    private val keys = listOf("image_settings", "image_service_keys", "video_settings", "video_service_keys")

    @Before fun clear() {
        keys.forEach { saved[it] = prefs.getString(it, null) }
        prefs.edit().apply { keys.forEach(::remove) }.commit()
    }

    @After fun restore() {
        prefs.edit().apply { keys.forEach { k -> saved[k]?.let { putString(k, it) } ?: remove(k) } }.commit()
    }

    // Its own objects per test: the app keeps one object for its whole life and would not see the cleared values.
    private val images by lazy { ImageModelSettings(prefs, KeystoreKeyCipher()) }
    private val videos by lazy { VideoSettings(prefs, KeystoreKeyCipher()) }

    private fun store(): ProviderStore {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return ProviderStore(tmp.root, AesGcmKeyCipher { key })
    }

    @Test fun withNoImageProviderItListsVendorsAndAddProviderOpensTheFilteredDirectory() {
        val asked = mutableListOf<VendorDirectoryRequest.Ask>()
        compose.setContent { EzerTheme { ImageModelScreen(store(), onBack = {}, settings = images, onAsk = { asked += it }) } }
        compose.onNodeWithTag("image-none").assertIsSelected()
        compose.onNodeWithTag("unconnected-zhipu").performScrollTo()
        compose.onNodeWithTag("media-add-provider").performScrollTo().performClick()
        assertEquals(listOf(VendorDirectoryRequest.Ask(Ability.Image)), asked)
    }

    @Test fun aConnectedProvidersImageModelsArePickedDirectly() {
        val s = store()
        s.connect("Z.ai", ProviderConfig.Kind.OpenAiCompat, "https://api.z.ai/api/paas/v4", "key", emptyList<ListedModel>())
        compose.setContent { EzerTheme { ImageModelScreen(s, onBack = {}, settings = images) } }
        compose.onNodeWithTag("unconnected-bailian").assertDoesNotExist()
        compose.onNodeWithTag("media-try").assertDoesNotExist()
        compose.onNodeWithTag("media-model-cogview-4-250304").performScrollTo().performClick()
        val choice = images.state.value.choice!!
        assertEquals("cogview-4-250304", choice.model)
        assertEquals(ImageProtocol.Zhipu, choice.protocol)
        compose.onNodeWithTag("media-try").assertExists()
        compose.onNodeWithText("Try").assertExists()
    }

    @Test fun anOldImageServiceIsAGroupThatTakesATypedModelAndCanBeDeleted() {
        val service = ImageService("image-service-1", "relay.example.com", "https://relay.example.com/v1", ImageProtocol.OpenAiImages)
        prefs.edit().putString("image_settings",
            """{"services":[{"id":"${service.id}","name":"${service.name}","baseUrl":"${service.baseUrl}","protocol":"${service.protocol.wire}"}]}""",
        ).commit()
        compose.setContent { EzerTheme { ImageModelScreen(store(), onBack = {}, settings = images) } }
        compose.onNodeWithText("relay.example.com").assertExists()
        compose.onNodeWithTag("media-manual-${service.id}").performScrollTo().performTextInput("flux")
        compose.onNodeWithTag("media-manual-use-${service.id}").performClick()
        assertEquals("flux", images.state.value.choice!!.model)
        compose.onNodeWithTag("media-model-flux").assertIsSelected()

        compose.onNodeWithText("Delete this image service").performScrollTo().performClick()
        compose.onNodeWithTag("image-none").assertIsSelected()
        assertNull(images.state.value.choice)
    }

    @Test fun klingHasItsOwnKeyPageAndItsFirstModelIsSelected() {
        compose.setContent { EzerTheme { VideoModelScreen(store(), onBack = {}, settings = videos) } }
        compose.onNodeWithTag("video-none").assertIsSelected()
        compose.onNodeWithTag("unconnected-kling").performScrollTo().performClick()
        compose.onNodeWithTag("video-vendor-key").performTextInput("kling-key")
        compose.onNodeWithTag("video-vendor-save").performClick()

        val choice = videos.state.value.choice!!
        assertEquals("kling-4.0", choice.model)
        assertEquals("kling", choice.backendId)
        assertEquals("kling-key", videos.serviceKey(choice.providerId))
        compose.onNodeWithTag("media-model-kling-4.0").assertIsSelected()
        compose.onNodeWithText("Try").assertExists()
        compose.onNodeWithTag("unconnected-kling").assertDoesNotExist()
    }
}
