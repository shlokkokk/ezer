package com.shlok.ezer.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasNoClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.settings.ChosenPeople
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.settings.Problem
import com.shlok.ezer.strings.voiceEngine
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
    private fun Assistant() = AssistantSettings(
        summaries, onBack = {}, onOpenPage = { opened += it.name },
        onOpenPersonas = { opened += "personas" }, onOpenMemory = { opened += "memory" }, onOpenSkills = { opened += "skills" },
    )

    @Test fun homeOpensAllEightSections() {
        show { Home() }
        tapAll(
            "Assistant" to "Assistant", "Models" to "models", "Voice and calls" to "VoiceCalls", "Phone control" to "PhoneOps",
            "Floating capsule" to "Capsule", "Connections" to "Connections", "Safety and privacy" to "Safety", "App" to "App",
        )
        compose.onAllNodesWithTag("settings-status").assertCountEquals(0)
    }

    /** What needs the user says so where the settings start, and nothing else does. */
    @Test fun sectionsSayWhatNeedsYou() {
        val asking = summaries.copy(channelsAsking = listOf("Discord"), readNotices = true, noticesBlocked = true)
        show {
            SettingsContent(
                status = ready, androidRelease = "14", mainModel = "DeepSeek V3", onBack = {}, onProblem = {}, onOpenModels = {},
                summaries = asking, permissions = "2 missing" to ValueTone.Warn,
            )
        }
        compose.onNode(hasText("Discord is disconnected", substring = true) and hasClickAction()).assertExists()
        looks("home-needs-you")
        assertEquals("2 channels are disconnected", channelsNeedYou(listOf("Discord", "Slack")))
    }

    /** Calls that cannot work say so on the way to them, and a tap leads to what is left. */
    @Test fun callsSayWhatIsLeftAndOpenIt() {
        val routes = mutableListOf<SettingsRoute>()
        show {
            VoiceCallsSettings(onBack = {}, onOpen = { routes += it }, values = VoiceChoices("This phone", com.shlok.ezer.strings.S.voiceEngine.hubNone, "Step by step"),
                callsOn = true, callStepsLeft = 2)
        }
        compose.onNodeWithTag("phone-calls-row").performScrollTo().performClick()
        assertEquals(listOf<SettingsRoute>(SettingsRoute.CallsAt("Checklist")), routes)
        compose.onNode(hasText("2 to finish")).assertExists()
        looks("voice-calls-left")
    }

    @Test fun homeSaysThatCallsCannotWork() {
        show {
            SettingsContent(
                status = ready, androidRelease = "14", mainModel = "DeepSeek V3", onBack = {}, onProblem = {}, onOpenModels = {},
                summaries = summaries.copy(callsOn = true, callStepsLeft = 1),
            )
        }
        compose.onNode(hasText("AI phone calls can’t work yet. Steps left: 1", substring = true) and hasClickAction()).assertExists()
        looks("home-calls-left")
    }

    @Test fun assistantRowsOpenTheirPages() {
        show { Assistant() }
        tapAll(
            "Name and personality" to "personas", "Memory" to "memory", "Skills" to "skills", "Saved tasks" to "Recommendations",
            "Read notifications" to "Proactive",
        )
    }

    @Test fun diagnosticsAreOnlyInTheDeveloperOptions() {
        show { Assistant() }
        compose.onAllNodes(hasText("Notification diagnostics")).assertCountEquals(0)
    }

    @Test fun voiceRowsOpenTheirPages() {
        show { VoiceCallsSettings(onBack = {}, onOpen = { opened += (it as? SettingsRoute.ModelRoute)?.route?.name ?: "$it" }, values = VoiceChoices("This phone", "gemini-3-flash-tts", "Step by step")) }
        tapAll(
            "Voice input" to "Speech", "Read replies aloud" to "Voice", "Live calls" to "CallMode", "AI phone calls" to "Calls",
            "Voice services" to "VoiceServices", "Offline listening" to "VoicePacks",
        )
    }

    @Test fun connectionRowsOpenTheirPages() {
        show { ConnectionsSettings(summaries, onBack = {}, onOpenPage = { opened += it.name }) }
        tapAll("Messaging channels" to "MessagingChannels", "Use from other AIs" to "ComputerAccess", "MCP servers" to "McpServers")
    }

    private val tools = AppToolRows(proxy = "", sandbox = com.shlok.ezer.core.sandbox.SandboxStatus.Ready(network = false), pluginsCount = 2, developer = true)

    @Test fun developerOptionsStayHiddenInARelease() {
        show { AppSettings(summaries, "English", onBack = {}, onOpenPage = {}, onOpenAbout = {}, tools = tools.copy(developer = false)) }
        compose.onAllNodes(hasText("Developer options")).assertCountEquals(0)
    }

    @Test fun appLooks() { show { AppSettings(summaries, "English", onBack = {}, onOpenPage = {}, onOpenAbout = {}, tools = tools) }; looks("app-light") }

    @Test fun safetyLooks() { show { SafetySettings("Notifications: off" to ValueTone.Warn, blockedApps = 2, onBack = {}, onOpenPage = {}, approval = ApprovalMode.Balanced) }; looks("safety-light") }

    @Test fun askingLessIsConfirmedAndAskingMoreIsNot() {
        val picked = mutableListOf<ApprovalMode>()
        show { SafetySettings(null, blockedApps = 0, onBack = {}, onOpenPage = {}, approval = ApprovalMode.Balanced, onApproval = { picked += it }) }
        compose.onNodeWithTag("approval-Autonomous").performClick()
        compose.onNodeWithTag("confirm-no").performClick()
        assertEquals(emptyList<ApprovalMode>(), picked)
        compose.onNodeWithTag("approval-Autonomous").performClick()
        compose.onNodeWithTag("approval-yes").performClick()
        compose.onNodeWithTag("approval-Ask").performClick()
        compose.onNodeWithTag("approval-Balanced").performClick()
        assertEquals(listOf(ApprovalMode.Autonomous, ApprovalMode.Ask), picked)
    }

    @Test fun connectionsLooks() { show { ConnectionsSettings(summaries, onBack = {}, onOpenPage = {}) }; looks("connections-light") }

    /** With text a little larger than usual, a value at the end broke the title of its row in two. */
    @Config(qualifiers = "en-rUS-w384dp-h832dp-night-xxhdpi", fontScale = 1.15f)
    @Test fun aTitleStaysOnOneLineWhenItHasRoom() {
        var lines = 0
        show(GalleryLook(dark = true)) {
            Column {
                Box(Modifier.weight(1f)) { ConnectionsSettings(summaries.copy(connectedChannels = 0), onBack = {}, onOpenPage = {}) }
                Box(Modifier.weight(1.4f)) { AppSettings(summaries, "Follow system", onBack = {}, onOpenPage = {}, onOpenAbout = {}, tools = tools) }
            }
        }
        for (title in listOf("Messaging channels", "Use from other AIs", "Language & appearance", "Backup & data", "Files and scripts")) {
            compose.onNode(hasText(title) and hasNoClickAction(), useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { read ->
                val found = mutableListOf<TextLayoutResult>().also { read(it) }
                lines = found.single().lineCount
            }
            assertEquals(title, 1, lines)
        }
        looks("rows-larger-text")
    }

    @Test fun safetyRowsOpenTheirPages() {
        show { SafetySettings("Notifications: off" to ValueTone.Warn, blockedApps = 2, onBack = {}, onOpenPage = { opened += it.name }) }
        tapAll("Permissions" to "Permissions", "App access" to "AppAccess", "People you picked" to "People")
    }

    private val picked = listOf(
        ChosenPeople.Choice("nora", "com.chat", ChosenPeople.Someone("Nora -", listOf("+91 91234 56789"), "2")),
        ChosenPeople.Choice("leo", "ezer:phone", ChosenPeople.Someone("Leo Miller")),
    )

    @Test fun peopleLooks() { show { PeoplePage(picked, onBack = {}, onForget = {}) { if (it == "com.chat") "WhatsApp" else null } }; looks("people-light") }

    @Test fun aPickedPersonIsForgottenAfterAYes() {
        val forgotten = mutableListOf<String>()
        show { PeoplePage(picked, onBack = {}, onForget = { forgotten += it.said }) { null } }
        compose.onNodeWithTag("people-forget-1").performClick()
        compose.onNodeWithTag("confirm-no").performClick()
        assertEquals(emptyList<String>(), forgotten)
        compose.onNodeWithTag("people-forget-1").performClick()
        compose.onNodeWithTag("confirm-yes").performClick()
        assertEquals(listOf("leo"), forgotten)
    }

    @Test fun appRowsOpenTheirPages() {
        show { AppSettings(summaries, "English", onBack = {}, onOpenPage = { opened += it.name }, onOpenAbout = { opened += "about" }, tools = tools, onOpenProxy = { opened += "proxy" }) }
        tapAll("Language & appearance" to "Language", "Backup & data" to "Backup", "Plugins" to "Plugins", "Files and scripts" to "Sandbox", "Network proxy" to "proxy", "Developer options" to "Developer", "About Ezer" to "about")
    }

    @Test fun missingPermissionsShowOnlyWhilePhoneControlWorks() {
        show { Home(permissions = "2 are off" to ValueTone.Warn) }
        compose.onAllNodes(hasText("2 are off", substring = true)).assertCountEquals(1)
    }

    @Test fun aBrokenPhoneControlIsNamedFirst() {
        show { Home(status = off, permissions = "2 are off" to ValueTone.Warn) }
        compose.onAllNodes(hasText("2 are off", substring = true)).assertCountEquals(0)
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
