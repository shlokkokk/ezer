package com.shlok.ezer.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.settings.Problem
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.ValueTone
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

/** Taps through the settings home page and its section pages, and compares how they look. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class SettingsSectionsTest {
    @get:Rule val compose = createComposeRule()

    private val ready = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)
    private val off = ready.copy(accessibility = AccessibilityState.Off)
    private val summaries = SettingsRowSummaries(
        connectedChannels = 1, computerAccess = false, mcpServersCount = 2, memoryCount = 12, skillsCount = 3, capsuleModeLabel = "During tasks",
        aboutTrailing = { RowValue("0.2.0 available", ValueTone.Plain) },
    )
    private val opened = mutableListOf<String>()

    private fun show(look: GalleryLook = GalleryLook(), page: @Composable () -> Unit) = compose.setContent {
        GalleryFrame(look) { Box(Modifier.testTag("page").size(360.dp, 800.dp).background(EzerTheme.colors.bg)) { page() } }
    }

    private fun tapAll(vararg rows: Pair<String, String>) {
        for ((title, _) in rows) compose.onNode(hasText(title) and hasClickAction()).performScrollTo().performClick()
        assertEquals(rows.map { it.second }, opened)
    }

    private fun looks(name: String) =
        compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))

    @Composable
    private fun Home(status: SystemStatus = ready, permissions: Pair<String, ValueTone>? = null, update: String? = null, model: String? = "DeepSeek V3") =
        SettingsContent(
            status = status, androidRelease = "14", mainModel = model, onBack = {}, onProblem = { opened += "$it" },
            onOpenModels = { opened += "models" }, onOpenSection = { opened += it.name },
            permissions = permissions, summaries = summaries, updateVersion = update,
        )

    @Composable
    private fun Assistant(developer: Boolean = false) = AssistantSettings(
        summaries, onBack = {}, onOpenPage = { opened += it.name },
        onOpenPersonas = { opened += "personas" }, onOpenMemory = { opened += "memory" }, onOpenSkills = { opened += "skills" }, showDeveloper = developer,
    )

    @Test fun homeOpensAllEightSections() {
        show { Home() }
        tapAll(
            "Assistant" to "Assistant", "Models" to "models", "Voice and calls" to "VoiceCalls", "Phone control" to "PhoneOps",
            "Floating capsule" to "Capsule", "Connections" to "Connections", "Safety and privacy" to "Safety", "App" to "App",
        )
        compose.onAllNodesWithTag("settings-status").assertCountEquals(0)
    }

    @Test fun assistantRowsOpenTheirPages() {
        show { Assistant(developer = true) }
        tapAll(
            "Persona" to "personas", "Memory" to "memory", "Skills" to "skills", "Saved tasks" to "Recommendations",
            "Read notifications" to "Proactive", "Notification diagnostics" to "ProactiveDiag",
        )
    }

    @Test fun diagnosticsStayHiddenWithoutDeveloperOptions() {
        show { Assistant() }
        compose.onAllNodes(hasText("Notification diagnostics")).assertCountEquals(0)
    }

    @Test fun voiceRowsOpenTheirPages() {
        show { VoiceCallsSettings(onBack = {}, onOpen = { opened += (it as? SettingsRoute.ModelRoute)?.route?.name ?: "$it" }, values = VoiceChoices("This phone", "gemini-3-flash-tts", "Step by step")) }
        tapAll(
            "Voice input" to "Speech", "Read replies aloud" to "Voice", "Call mode" to "CallMode", "AI phone calls" to "Calls",
            "Voice services" to "VoiceServices", "Voice packs" to "VoicePacks",
        )
    }

    @Test fun connectionRowsOpenTheirPages() {
        show { ConnectionsSettings(summaries, onBack = {}, onOpenPage = { opened += it.name }) }
        tapAll("Messaging channels" to "MessagingChannels", "Use from other AIs" to "ComputerAccess", "MCP servers" to "McpServers")
    }

    @Test fun safetyRowsOpenTheirPages() {
        show { SafetySettings("1 to fix" to ValueTone.Warn, onBack = {}, onOpenPage = { opened += it.name }) }
        tapAll("Permissions" to "Permissions", "App access" to "AppAccess", "Environment variables" to "EnvVars")
    }

    @Test fun appRowsOpenTheirPages() {
        show { AppSettings(summaries, "English", onBack = {}, onOpenPage = { opened += it.name }, onOpenAbout = { opened += "about" }) }
        tapAll("Language & appearance" to "Language", "Backup & data" to "Backup", "Advanced" to "Advanced", "About Ezer" to "about")
    }

    @Test fun missingPermissionsShowOnlyWhilePhoneControlWorks() {
        show { Home(permissions = "2 to fix" to ValueTone.Warn) }
        compose.onAllNodes(hasText("2 to fix", substring = true)).assertCountEquals(1)
    }

    @Test fun aBrokenPhoneControlIsNamedFirst() {
        show { Home(status = off, permissions = "2 to fix" to ValueTone.Warn) }
        compose.onAllNodes(hasText("2 to fix", substring = true)).assertCountEquals(0)
        compose.onNodeWithTag("settings-status").assertExists()
    }

    @Test fun homeLooks() { show { Home(update = "0.2.0") }; looks("home-light") }

    @Test fun homeLooksDark() { show(GalleryLook(dark = true)) { Home() }; looks("home-dark") }

    @Test fun homeLooksWithAProblem() { show { Home(status = off, model = null) }; looks("home-problem") }

    @Test fun homeLooksInLargeText() { show(GalleryLook(largeText = true)) { Home(update = "0.2.0", model = "anthropic/a-very-long-model-name-2026-12-24") }; looks("home-large-text") }

    @Test fun assistantLooks() { show { Assistant() }; looks("assistant-light") }

    @Test fun voiceLooks() { show { VoiceCallsSettings(onBack = {}, onOpen = {}, values = VoiceChoices("This phone", "gemini-3-flash-tts", "Step by step")) }; looks("voice-light") }

    @Test fun phoneConnectionProblemOpensItsFix() {
        val problem = Problem.Accessibility(AccessibilityState.Off)
        show { Home(status = off) }
        compose.onNode(hasText(StatusCopy.banner(problem).link) and hasClickAction()).performClick()
        assertEquals(listOf("$problem"), opened)
    }
}
