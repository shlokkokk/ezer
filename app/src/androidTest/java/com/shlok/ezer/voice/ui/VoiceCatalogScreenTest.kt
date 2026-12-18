package com.shlok.ezer.voice.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.voice.model.VoiceAccountResolver
import com.shlok.ezer.voice.model.VoiceAdapterRegistry
import com.shlok.ezer.voice.model.VoiceCatalogBackend
import com.shlok.ezer.voice.model.VoiceCatalogStore
import com.shlok.ezer.voice.model.VoiceCredentialStore
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class VoiceCatalogScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createComposeRule()

    private fun show(): VoiceModelEnvironment {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val catalog = VoiceCatalogStore(
            object : VoiceCatalogBackend {
                override fun read(): String? = null
                override fun write(value: String): Boolean = true
            },
            migrated = true,
        )
        val credentials = VoiceCredentialStore.create(context)
        val environment = VoiceModelEnvironment(
            catalog = catalog,
            accountResolver = VoiceAccountResolver(ProviderStore.get(context), credentials),
            registry = VoiceAdapterRegistry(),
            credentials = credentials,
            credentialStore = credentials,
        )
        compose.setContent { VoiceCatalogScreen(environment, onBack = {}) }
        return environment
    }

    private fun click(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
    }

    @Test fun catalogListsSystemModelWithCapabilityBadge() {
        show()
        compose.onNodeWithTag("voice-model-system-stt").assertExists()
        compose.onNodeWithTag("voice-cap-stt-system-stt").assertExists()
    }

    @Test fun missingRequiredFieldsAreFlaggedOnTheirOwnFields() {
        show()
        compose.onNodeWithTag("voice-catalog-add").performClick()

        click("voice-catalog-save-unverified")
        compose.onNodeWithTag("voice-catalog-service-name-error").assertExists()
        compose.onNodeWithTag("voice-catalog-model-id-error").assertExists()

        compose.onNodeWithTag("voice-catalog-service-name").performTextInput("Local service")
        compose.onNodeWithTag("voice-catalog-service-name-error").assertDoesNotExist()
        compose.onNodeWithTag("voice-catalog-model-id-error").assertExists()

        compose.onNodeWithTag("voice-catalog-model-id").performTextInput("test-model")
        click("voice-catalog-save-unverified")
        compose.onNodeWithTag("voice-catalog-model-id-error").assertDoesNotExist()
        compose.onNodeWithTag("voice-model-test-model").assertExists()
    }

    @Test fun capabilityRowTogglesFromTheWholeLine() {
        show()
        compose.onNodeWithTag("voice-catalog-add").performClick()
        click("voice-catalog-cap-stt")
        compose.onNodeWithTag("voice-catalog-stt-protocol-AudioTranscriptions").assertExists()
        click("voice-catalog-cap-stt")
        compose.onNodeWithTag("voice-catalog-stt-protocol-AudioTranscriptions").assertDoesNotExist()
    }

    @Test fun addEditAndDeleteSelfHostedModel() {
        show()
        val modelId = "test-" + UUID.randomUUID().toString().substring(0, 8)

        // Add
        compose.onNodeWithTag("voice-catalog-add").performClick()
        compose.onNodeWithTag("voice-catalog-service-name").performTextInput("Local service")
        compose.onNodeWithTag("voice-catalog-model-id").performTextInput(modelId)
        compose.onNodeWithTag("voice-catalog-display-name").performTextInput("Test model")
        click("voice-catalog-cap-stt")
        click("voice-catalog-save-unverified")
        compose.onNodeWithTag("voice-model-$modelId").assertExists()
        compose.onNodeWithTag("voice-cap-stt-$modelId").assertExists()

        // Edit
        click("voice-model-edit-$modelId")
        compose.onNodeWithTag("voice-catalog-display-name").performTextClearance()
        compose.onNodeWithTag("voice-catalog-display-name").performTextInput("Test model X")
        click("voice-catalog-save-unverified")
        compose.onNodeWithText("Test model X").assertExists()

        click("voice-model-delete-$modelId")
        compose.onNodeWithText("“Test model X” and its capabilities will be removed from this device. This cannot be undone.").assertExists()
        compose.onNodeWithTag("voice-catalog-delete-confirm").performClick()
        compose.onNodeWithTag("voice-model-$modelId").assertDoesNotExist()
    }
}
