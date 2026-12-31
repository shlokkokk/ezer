package com.shlok.ezer.settings.ui.models

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderPresets
import com.shlok.ezer.settings.RoleChoices
import com.shlok.ezer.settings.Vendors
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.assertForEveryone
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The first page about models: how to get in, then which provider, then that it works. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h960dp-notnight-xhdpi")
class ModelFirstSetupTest {
    @get:Rule val compose = createComposeRule()
    private val done = mutableListOf<String>()
    private val empty = ModelSetupUi(AddForm.of(ProviderPresets.all.first()))
    private val groq = Provider("b", "Groq", ProviderConfig.Kind.OpenAiCompat, "https://b.example.com/v1", listOf(ListedModel("llama-3.3-70b")))
    private val connected = empty.copy(
        providers = listOf(groq), keyed = setOf("b"), roles = RoleChoices(main = "main"),
        configs = listOf(ProviderConfig("main", groq.kind, groq.baseUrl, "llama-3.3-70b", Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false), groq.name, groq.id)),
    )
    private val actions = ModelSetupActions(
        next = { done += "next" }, setManual = { done += "by name $it" },
        directory = VendorDirectoryActions(pick = { done += it.id }, signIn = { done += "sign in" }, local = { done += "local" }, custom = { done += "custom" }),
    )

    private fun show(ui: ModelSetupUi, look: GalleryLook = GalleryLook()) =
        compose.setContent { GalleryFrame(look) { ModelSetupContent(ui, onboarding = true, actions = actions, onBack = {}) } }

    private fun looks(name: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))
    }

    @Test fun everyWayInIsOneTap() {
        show(empty)
        looks("model-setup")
        compose.assertForEveryone()
        for (tag in listOf("vendor-signin", "vendor-local", "vendor-custom", "vendor-gemini", "vendor-deepseek")) compose.onNodeWithTag(tag).performScrollTo().performClick()
        assertEquals(listOf("sign in", "local", "custom", "gemini", "deepseek"), done)
        compose.onNodeWithTag("setup-next").assertIsNotEnabled()
    }

    @Test fun nothingIsCutOffInLargeText() {
        show(empty, GalleryLook(largeText = true))
        looks("model-setup-large")
        compose.assertForEveryone()
    }

    @Test fun fromRightToLeftInDark() {
        show(empty, GalleryLook(dark = true, rightToLeft = true))
        looks("model-setup-dark-rtl")
        compose.assertForEveryone()
    }

    @Test fun onceConnectedItSaysSoAndGoesOn() {
        show(connected)
        looks("model-setup-ready")
        compose.assertForEveryone()
        compose.onNodeWithTag("setup-model-ready").assertIsDisplayed()
        compose.onNodeWithTag("setup-next").performClick()
        assertEquals(listOf("next"), done)
    }

    private fun form(ui: ModelSetupUi) = compose.setContent {
        val vendor = Vendors.byId("gemini")!!
        GalleryFrame(GalleryLook()) {
            Page(vendor.name, onBack = {}) { VendorKeyForm(ui, actions, vendor.presets, vendor, VendorFormActions({}, {}, {})) }
        }
    }

    @Test fun theKeyComesFirst() {
        form(empty.copy(form = AddForm.of(ProviderPresets.all.first { it.label == "Gemini" })))
        looks("model-key")
        compose.assertForEveryone()
        compose.onNodeWithTag("setup-key-website").assertIsDisplayed()
        compose.onNodeWithTag("setup-manual-model").performScrollTo().performClick()
        assertEquals(listOf("by name true"), done)
    }

    /** The ring turns without end, so the clock is stopped. */
    @Test fun testingSaysWhatItIsDoing() {
        compose.mainClock.autoAdvance = false
        form(empty.copy(form = AddForm.of(ProviderPresets.all.first { it.label == "Gemini" }).copy(
            apiKey = "a-key", test = ListState.Running, progress = TestProgress(listed = 12, trying = "gemini-flash"))))
        compose.mainClock.advanceTimeBy(2_000)
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "model-key-testing.png"))
        compose.onNodeWithTag("vendor-steps").assertIsDisplayed()
    }
}
