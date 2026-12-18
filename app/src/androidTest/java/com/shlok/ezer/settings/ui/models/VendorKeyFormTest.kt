package com.shlok.ezer.settings.ui.models

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderPresets
import com.shlok.ezer.settings.Vendors
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VendorKeyFormTest {
    @get:Rule val compose = createComposeRule()
    private val zhipu = Vendors.byId("zhipu")!!
    private var ui by mutableStateOf(ModelSetupUi(form = AddForm.of(AddForm.presetFor("Z.ai"))))

    private fun show(presets: List<String> = zhipu.presets, vendor: com.shlok.ezer.settings.Vendor? = zhipu) {
        val actions = ModelSetupActions(selectPreset = { l -> ui = ui.copy(form = AddForm.of(AddForm.presetFor(l))) })
        compose.setContent {
            EzerTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    VendorKeyForm(ui, actions, presets, vendor, VendorFormActions(
                        useCustomUrl = { ui = ui.copy(form = ui.form.copy(customUrl = true)) }, testAndSave = {}, done = {},
                    ))
                }
            }
        }
    }

    @Test fun addressFollowsThePresetChip() {
        show()
        compose.onNodeWithTag("vendor-base-url").assertTextEquals("https://api.z.ai/api/paas/v4")
        compose.onNodeWithTag("preset-Z.ai Coding Plan").performClick()
        compose.onNodeWithTag("vendor-base-url").assertTextEquals("https://api.z.ai/api/coding/paas/v4")
        compose.onNodeWithTag("preset-custom-url").performClick()
        compose.onNodeWithTag("vendor-base-url").assertDoesNotExist()
        compose.onNodeWithTag("setup-base-url").assertExists()
    }

    @Test fun saveUntestedOnlyAfterAFailedTest() {
        show()
        compose.onNodeWithTag("setup-save-untested").assertDoesNotExist()
        ui = ui.copy(form = ui.form.copy(test = ListState.Failed("401")))
        compose.onNodeWithTag("setup-test-failed").performScrollTo()
        compose.onNodeWithTag("setup-save-untested").performScrollTo()
    }

    @Test fun savedShowsChatAndOtherModels() {
        val models = (1..8).map { ListedModel("glm-$it") } + ListedModel("embedding-3") + ListedModel("cogview-4")
        val p = Provider("p1", "Z.ai", ProviderConfig.Kind.OpenAiCompat, "https://api.z.ai/api/paas/v4", models)
        ui = ui.copy(providers = listOf(p), saved = SavedProvider("p1", fromCatalog = false))
        show()
        compose.onNodeWithTag("vendor-saved").assertExists()
        compose.onNodeWithTag("vendor-chat-all").performScrollTo().performClick()
        compose.onNodeWithTag("vendor-other").performScrollTo()
        compose.onNodeWithTag("vendor-done").performScrollTo()
    }

    @Test fun localModelsOfferBothPresetsWithAnEditableAddress() {
        ui = ModelSetupUi(form = AddForm.of(AddForm.presetFor("Ollama")))
        show(listOf("Ollama", "LM Studio"), null)
        compose.onNodeWithTag("setup-base-url").assertExists()
        compose.onNodeWithTag("preset-custom-url").assertDoesNotExist()
        compose.onNodeWithTag("setup-self-hosted").performScrollTo()
        compose.onNodeWithTag("preset-LM Studio").performClick()
        compose.onNodeWithTag("setup-base-url").assertExists()
    }

    @Test fun customEndpointAsksForKindAddressAndName() {
        ui = ModelSetupUi(form = AddForm.of(ProviderPresets.custom))
        show(listOf(ProviderPresets.custom.label), null)
        compose.onNodeWithTag("setup-base-url").assertExists()
        compose.onNodeWithTag("setup-name").assertExists()
        compose.onNodeWithTag("setup-nickname").assertDoesNotExist()
        compose.onNodeWithTag("preset-custom-url").assertDoesNotExist()
    }

    @Test fun cloudflareAsksForTheAccountId() {
        val cf = Vendors.byId("cloudflare")!!
        ui = ModelSetupUi(form = AddForm.of(AddForm.presetFor("Cloudflare Workers AI")))
        show(cf.presets, cf)
        compose.onNodeWithTag("setup-account-id").assertExists()
        compose.onNodeWithTag("setup-base-url").assertDoesNotExist()
        compose.onNodeWithTag("preset-custom-url").assertDoesNotExist()
    }
}
