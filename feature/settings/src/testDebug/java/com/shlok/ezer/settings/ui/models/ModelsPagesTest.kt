package com.shlok.ezer.settings.ui.models

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderPresets
import com.shlok.ezer.settings.RoleChoice
import com.shlok.ezer.settings.RoleChoices
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The models page and the page of each model. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class ModelsPagesTest {
    @get:Rule val compose = createComposeRule()
    private val done = mutableListOf<String>()

    private fun account(id: String, name: String, vararg models: String) =
        Provider(id, name, ProviderConfig.Kind.OpenAiCompat, "https://$id.example.com/v1", models.map { ListedModel(it) })
    private val deepseek = account("a", "DeepSeek", "deepseek-chat")
    private val groq = account("b", "Groq", "llama-3.3-70b", "llama-3.1-8b")
    private val router = account("c", "OpenRouter", "qwen-vl-max")
    private fun model(id: String, p: Provider, name: String, eyes: Boolean = false) =
        ProviderConfig(id, p.kind, p.baseUrl, name, Capabilities(toolCalls = true, vision = eyes, contextTokens = 64_000, reasoning = false), p.name, p.id)
    private val configs = listOf(
        model("main", deepseek, "deepseek-chat"), model("one", groq, "llama-3.3-70b"), model("two", router, "qwen-vl-max", eyes = true),
    )

    private fun ui(roles: RoleChoices) = ModelSetupUi(
        AddForm.of(ProviderPresets.all.first()), providers = listOf(deepseek, groq, router), configs = configs, roles = roles,
        keyed = setOf("a", "b", "c"),
    )
    private val full = RoleChoices(main = "main", vision = RoleChoice.Model("two"), light = RoleChoice.SameAsMain).withFallbacks(ModelRole.Main, listOf("one", "two"))

    private fun show(look: GalleryLook = GalleryLook(), page: @Composable () -> Unit) = compose.setContent {
        GalleryFrame(look) { Box(Modifier.testTag("page").size(360.dp, 800.dp).background(EzerTheme.colors.bg)) { page() } }
    }

    private fun looks(name: String) =
        compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))

    /** What is kept on the phone is read in the background and shows a moment later. */
    private fun storedValuesShow() = compose.waitUntil(10_000) {
        compose.onAllNodes(hasTestTag("models-web-search") and (hasText("Off") or hasAnyDescendant(hasText("Off"))), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    /** Hands the last change to the page before the stopped clock moves on. */
    private fun after(ms: Long) {
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    @Composable
    private fun Models(ui: ModelSetupUi) = ModelSetupContent(
        ui, onboarding = false, onBack = {},
        actions = ModelSetupActions(openRole = { done += "$it" }, openImage = {}, openVideo = {}, openUsage = {}, openDecision = {}, openWebSearch = {}, openProviders = { done += "accounts" }),
    )

    @Composable
    private fun Role(ui: ModelSetupUi, role: ModelRole) = ModelRolePage(
        ui, role,
        RolePageActions(choose = { done += "choose" }, pickBackup = { done += "pick $it" }, removeBackup = { done += "remove $it" }, moveBackup = { a, b -> done += "move $a $b" }),
        onBack = {},
    )

    @Test fun everyModelHasItsOwnRow() {
        show { Models(ui(full)) }
        storedValuesShow()
        looks("models")
        for (role in ModelRole.entries) compose.onNodeWithTag("role-${role.name.lowercase()}").performScrollTo().performClick()
        compose.onNodeWithTag("models-providers").performScrollTo().performClick()
        assertEquals(listOf("Main", "Vision", "Light", "accounts"), done)
    }

    @Test fun modelsInDark() { show(GalleryLook(dark = true)) { Models(ui(full)) }; storedValuesShow(); looks("models-dark") }

    @Test fun backupsCanBeChangedAddedAndRemoved() {
        show { Role(ui(full), ModelRole.Main) }
        looks("model-main")
        compose.onNodeWithTag("role-model").performClick()
        compose.onNodeWithTag("role-backup-1").performClick()
        compose.onNodeWithTag("role-backup-add").performScrollTo().performClick()
        assertEquals(listOf("choose", "pick 1", "pick 2"), done)
    }

    @Test fun aRemovedBackupCanBeBroughtBackForAMoment() {
        show { Role(ui(full), ModelRole.Main) }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("role-backup-0-remove").performClick()
        after(1_000)
        looks("model-main-removed")
        compose.onNodeWithTag("role-backup-undo").performClick()
        after(10_000)
        assertEquals(emptyList<String>(), done)
        compose.onNodeWithTag("role-backup-0-remove").performClick()
        after(6_000)
        assertEquals(listOf("remove 0"), done)
    }

    @Test fun leavingThePageFinishesTheRemoval() {
        var open by mutableStateOf(true)
        show { if (open) Role(ui(full), ModelRole.Main) }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("role-backup-1-remove").performClick()
        after(500)
        open = false
        after(100)
        assertEquals(listOf("remove 1"), done)
    }

    private val google = Provider(
        "g", "Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
        listOf("gemma-4-26b-a4b-it", "gemini-2.5-pro", "gemini-3.5-flash", "gemini-3.5-flash-lite", "gemini-3.8-flash").map { ListedModel(it, toolCalls = true, vision = true, contextTokens = 1_000_000, reasoning = true) } +
            listOf("gemini-3.5-transcribe", "gemini-3.1-flash-lite-image", "gemini-omni-1.1-flash", "gemini-4-argon", "lyria-4").map { ListedModel(it) },
    )

    private fun tried(state: ListState?) = ModelSetupUi(
        AddForm.of(ProviderPresets.all.first()), providers = listOf(google), keyed = setOf("g"), configs = listOf(model("m", google, "gemma-4-26b-a4b-it")), roles = RoleChoices(main = "m"),
        manualPick = listOfNotNull(state?.let { "g" to it }).toMap(), tried = mapOf("g" to "gemini-2.5-pro"),
    )

    @Test fun aTestShowsAtTheTappedModelAndTheOthersStayUsable() {
        compose.mainClock.autoAdvance = false
        show(GalleryLook(dark = true)) { RolePickerContent(tried(ListState.Running), ModelRole.Main, RolePickerActions(pick = { _, m -> done += m }), onBack = {}) }
        after(700)
        compose.onNodeWithTag("model-tried", useUnmergedTree = true).assertIsDisplayed()
        looks("models-pick-testing")
        compose.onNodeWithText("gemini-3.8-flash", substring = true).assertIsEnabled().performClick()
        assertEquals(listOf("gemini-3.8-flash"), done)
    }

    @Test fun aModelThatCannotBeUsedSaysWhyWhereItWasTapped() {
        show { RolePickerContent(tried(ListState.Failed("The provider’s limit for gemini-2.5-pro is reached right now. Wait a minute and tap it again, or pick another model.")), ModelRole.Main, RolePickerActions(), onBack = {}) }
        compose.onNodeWithTag("model-tried", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("manual-model-failed").assertDoesNotExist()
        looks("models-pick-failed")
    }

    @Test fun modelsForOtherJobsAreFoldedAwayAndCanBeFound() {
        show { RolePickerContent(tried(null), ModelRole.Main, RolePickerActions(), onBack = {}) }
        compose.onNodeWithText("lyria-4", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("model-more").performScrollTo()
        compose.onNodeWithText("More models").performClick()
        compose.onNodeWithText("lyria-4", substring = true).assertExists()
    }

    @Test fun lightFollowsTheMainModel() {
        show { Role(ui(full), ModelRole.Light) }
        compose.onNodeWithTag("role-same-note").assertIsDisplayed()
        compose.onNodeWithTag("role-backup-add").assertDoesNotExist()
        looks("model-light")
    }

    @Test fun nothingChosenYet() {
        show { Role(ModelSetupUi(AddForm.of(ProviderPresets.all.first())), ModelRole.Main) }
        compose.onNodeWithTag("role-backup-add").assertDoesNotExist()
        compose.onNodeWithTag("role-model").performClick()
        assertEquals(listOf("choose"), done)
        looks("model-none")
    }
}
