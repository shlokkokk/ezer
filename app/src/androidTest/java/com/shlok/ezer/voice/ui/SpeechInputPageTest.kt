package com.shlok.ezer.voice.ui

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.settings.Ability
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderPresets
import com.shlok.ezer.settings.ui.models.AddForm
import com.shlok.ezer.settings.ui.models.ModelSetupUi
import com.shlok.ezer.settings.ui.models.VendorDirectoryRequest
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.voice.SpeechChoice
import com.shlok.ezer.voice.SystemCapability
import com.shlok.ezer.voice.model.SttBinding
import com.shlok.ezer.voice.model.SttProtocol
import com.shlok.ezer.voice.model.SttSelection
import com.shlok.ezer.voice.model.SttSelectionController
import com.shlok.ezer.voice.model.VoiceAccount
import com.shlok.ezer.voice.model.VoiceSelections
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot
import com.shlok.ezer.voice.model.VoiceModel
import com.shlok.ezer.voice.model.VoiceModelRef
import com.shlok.ezer.voice.model.VoiceService
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpeechInputPageTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()
    @get:Rule val compose = createComposeRule()

    private val openai = Provider("p1", "My OpenAI", ProviderConfig.Kind.OpenAiResponses, "https://api.openai.com/v1")

    private fun ui(stt: SttSelection) = ModelSetupUi(
        AddForm.of(ProviderPresets.all.first()), providers = listOf(openai),
        systemSpeech = SystemCapability(available = true, onDevice = false),
        sttCatalog = VoiceCatalogSnapshot(
            services = listOf(
                SttSelectionController.SYSTEM_STT_SERVICE,
                VoiceService("provider:p1", "p1", VoiceAccount.ExistingProvider("p1")),
                VoiceService("stt-live", "Live speech", VoiceAccount.VoiceOwned("s")),
            ),
            models = listOf(
                SttSelectionController.SYSTEM_STT_MODEL,
                VoiceModel("provider:p1", "gpt-transcribe", "gpt-transcribe", stt = SttBinding(SttProtocol.AudioTranscriptions)),
                VoiceModel("stt-live", "live", "Live Streaming", stt = SttBinding(SttProtocol.BailianStreaming)),
            ),
            selections = VoiceSelections(stt = stt),
        ),
    )

    @Test fun providersAreGroupedAndAddProviderOpensTheVoiceDirectory() {
        val picked = mutableListOf<Any>()
        val asked = mutableListOf<VendorDirectoryRequest.Ask>()
        compose.setContent {
            EzerTheme {
                SpeechInputPage(
                    ui(SttSelection.Model(SttSelectionController.SYSTEM_STT_REF)),
                    SpeechPickActions(pick = { picked += it }, pickRef = { picked += it }),
                    onBack = {}, onOpenVoicePacks = null, onAsk = { asked += it },
                )
            }
        }
        compose.onNodeWithTag("speech-system").assertIsSelected()
        compose.onNodeWithTag("speech-try").assertExists()
        compose.onNodeWithText("This phone").assertExists()
        compose.onNodeWithText("My OpenAI").performScrollTo()
        compose.onNodeWithText("Live speech").performScrollTo()
        compose.onNodeWithText("Text after you finish · Billed by usage").assertExists()

        compose.onNodeWithTag("voice-choice-stt-live-live").performScrollTo().performClick()
        assertEquals(listOf<Any>(VoiceModelRef("stt-live", "live", com.shlok.ezer.voice.model.VoiceCapability.STT)), picked)

        compose.onNodeWithTag("speech-off").performClick()
        assertEquals(SpeechChoice.Off, picked.last())

        compose.onNodeWithTag("media-add-provider").performScrollTo().performClick()
        assertEquals(listOf(VendorDirectoryRequest.Ask(Ability.Listen)), asked)
    }
}
