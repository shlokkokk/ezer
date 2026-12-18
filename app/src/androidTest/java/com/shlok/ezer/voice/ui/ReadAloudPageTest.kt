package com.shlok.ezer.voice.ui

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.settings.Ability
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.VoiceSettings
import com.shlok.ezer.settings.ui.models.VendorDirectoryRequest
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.voice.model.TtsSelectionController
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadAloudPageTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()
    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val voiceModels = VoiceModelEnvironment.get(context)
    private val settings = VoiceSettings.get(context)
    private var wasEnabled = true
    private var wasSelected = voiceModels.tts.current()

    @Before fun pickSystemVoice() {
        wasEnabled = settings.state.value.enabled
        wasSelected = voiceModels.tts.current()
        settings.setEnabled(true)
        voiceModels.tts.select(TtsSelectionController.SYSTEM_TTS_REF)
    }

    @After fun restore() {
        settings.setEnabled(wasEnabled)
        voiceModels.tts.select(wasSelected)
    }

    @Test fun offTurnsReadingOffAndPickingTheSystemVoiceTurnsItBackOn() {
        val asked = mutableListOf<VendorDirectoryRequest.Ask>()
        compose.setContent {
            EzerTheme { ReadAloudPage(voiceModels, settings, ProviderStore.get(context), onBack = {}, onAsk = { asked += it }) }
        }
        val system = "voice-choice-${TtsSelectionController.SYSTEM_TTS_REF.serviceId}-${TtsSelectionController.SYSTEM_TTS_REF.modelId}"
        compose.onNodeWithText("This phone").assertExists()
        compose.onNodeWithTag(system).assertIsSelected()
        compose.onNodeWithTag("read-aloud-try").assertExists()
        compose.onNodeWithTag("tts-voice").assertExists()
        compose.onNodeWithText("When to read").assertExists()

        compose.onNodeWithTag("read-aloud-off").performClick()
        compose.waitForIdle()
        assertFalse(settings.state.value.enabled)
        compose.onNodeWithTag("read-aloud-off").assertIsSelected()
        compose.onNodeWithText("When to read").assertDoesNotExist()
        compose.onNodeWithTag("read-aloud-try").assertDoesNotExist()

        compose.onNodeWithTag(system).performClick()
        compose.waitForIdle()
        assertTrue(settings.state.value.enabled)
        compose.onNodeWithTag(system).assertIsSelected()

        compose.onNodeWithTag("media-add-provider").performScrollTo().performClick()
        assertEquals(listOf(VendorDirectoryRequest.Ask(Ability.Speak)), asked)
    }
}
