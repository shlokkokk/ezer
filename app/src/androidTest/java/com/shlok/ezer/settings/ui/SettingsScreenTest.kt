package com.shlok.ezer.settings.ui

import com.shlok.ezer.core.device.shell.HelperRestart
import com.shlok.ezer.EnglishUi
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import com.shlok.ezer.core.search.WebSearchProvider
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.capsule.CapsuleMode
import com.shlok.ezer.core.agent.SpeedFlags
import com.shlok.ezer.core.cap.sandbox.SandboxStatus
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.ShizukuPlatformState
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.settings.Problem
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.settings.WebSearchConfig
import com.shlok.ezer.task.ParallelCapability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.Modifier
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import org.junit.runner.RunWith
import com.shlok.ezer.core.cap.phone.OperatingPace
import com.shlok.ezer.capsule.ui.CapsuleScreen
import com.shlok.ezer.ui.awaitOne
import com.shlok.ezer.ui.clickInDialog

@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createComposeRule()

    private val ready = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)

    private fun home(
        status: SystemStatus = ready,
        mainModel: String? = "DeepSeek",
        onProblem: (Problem) -> Unit = {},
        opened: MutableList<String> = mutableListOf(),
    ) {
        compose.setContent {
            SettingsContent(
                status = status, androidRelease = "14", mainModel = mainModel, onBack = {}, onProblem = onProblem,
                onOpenModels = { opened += "models" }, onOpenSection = { opened += it.name },
                summaries = SettingsRowSummaries(
                    capsuleModeLabel = "During tasks",
                    aboutTrailing = { androidx.compose.material3.Text("0.2.0 available") },
                ),
                updateVersion = "0.2.0",
            )
        }
    }

    
    private fun scrollTo(text: String) {
        compose.awaitOne(text).performScrollTo()
        compose.waitForIdle()
    }

    
    private fun homeRow(text: String) = compose.onAllNodesWithText(text).onLast().performScrollTo()

    @Test
    fun homeShowsGroupsStatusAndValues() {
        home()
        compose.onNodeWithTag("settings-status").assertDoesNotExist()
        compose.onAllNodesWithText("Models").assertCountEquals(1)
        for (gone in listOf("Capabilities", "Remote", "Preferences", "system", "Data and privacy", "Auto-archive chats", "Save action screenshots")) compose.onAllNodesWithText(gone).assertCountEquals(0)
        for (v in listOf("DeepSeek", "Available")) {
            scrollTo(v)
            compose.onNodeWithText(v).assertIsDisplayed()
        }
    }

    @Test
    fun homeOmitsStaticEntrySubtitles() {
        compose.setContent {
            SettingsContent(
                status = ready, androidRelease = "14", mainModel = "DeepSeek", onBack = {}, onProblem = {}, onOpenModels = {},
                summaries = SettingsRowSummaries(capsuleModeLabel = "Always"),
            )
        }
        val staticCopy = listOf(
            "Model set up · Phone control ready",
            "Models, providers and token usage",
            "Live voice · Carrier calls",
            "Give Ezer tasks from Telegram",
            "Read notifications from chosen apps",
            "Autonomous mode, pace, step limit and sound",
            "See task progress on screen while using other apps",
            "Choose how Ezer talks to you",
            "When it pops up, change in system settings",
            "Make Ezer your default assistant",
            "Memory, skills, routes and site sign-ins",
            "Export all data to a ZIP file, or restore from ZIP",
            "Manage names and content of saved tasks",
            "Per-app blocking and screen sharing permission",
            "Off by default · Trusted local config",
            "Extensions, network, runtime and maintenance",
        )
        for (text in staticCopy) compose.onAllNodesWithText(text).assertCountEquals(0)
        for (value in listOf("DeepSeek", "Available")) {
            scrollTo(value)
            compose.onNodeWithText(value).assertIsDisplayed()
        }
    }

    @Test
    fun homeRowsOpenTheirPages() {
        val opened = mutableListOf<String>()
        home(opened = opened)
        val sections = listOf("Assistant", "Models", "Voice and calls", "Phone control", "Floating capsule", "Connections", "Safety and privacy", "App")
        for (t in sections) homeRow(t).performClick()
        assertEquals(listOf("Assistant", "models", "VoiceCalls", "PhoneOps", "Capsule", "Connections", "Safety", "App"), opened)
        for (t in listOf("Scheduled task", "Files", "Mini apps", "Memory", "Saved tasks", "App access", "Task runs", "Advanced")) compose.onAllNodesWithText(t).assertCountEquals(0)
    }

    @Test
    fun sectionRowsOpenTheirPages() {
        val opened = mutableListOf<String>()
        var section by mutableStateOf(SettingsPage.Assistant)
        val summaries = SettingsRowSummaries(computerAccess = false, mcpServersCount = 0, memoryCount = 12, skillsCount = 3)
        compose.setContent {
            when (section) {
                SettingsPage.Assistant -> AssistantSettings(
                    summaries, onBack = {}, onOpenPage = { opened += it.name },
                    onOpenPersonas = { opened += "personas" }, onOpenMemory = { opened += "memory" }, onOpenSkills = { opened += "skills" },
                )
                SettingsPage.VoiceCalls -> VoiceCallsSettings(onBack = {}, onOpen = { opened += (it as? SettingsRoute.ModelRoute)?.route?.name ?: "$it" })
                SettingsPage.Connections -> ConnectionsSettings(summaries, onBack = {}, onOpenPage = { opened += it.name })
                SettingsPage.Safety -> SafetySettings(null, onBack = {}, onOpenPage = { opened += it.name })
                else -> AppSettings(summaries, null, onBack = {}, onOpenPage = { opened += it.name }, onOpenAbout = { opened += "about" })
            }
        }
        val rows = mapOf(
            SettingsPage.Assistant to listOf("Persona" to "personas", "Memory" to "memory", "Skills" to "skills", "Saved tasks" to "Recommendations", "Read notifications" to "Proactive"),
            SettingsPage.VoiceCalls to listOf(
                "Voice input" to "Speech", "Read replies aloud" to "Voice", "Call mode" to "CallMode", "AI phone calls" to "Calls",
                "Voice services" to "VoiceServices", "Voice packs" to "VoicePacks",
            ),
            SettingsPage.Connections to listOf("Messaging channels" to "MessagingChannels", "Use from other AIs" to "ComputerAccess", "MCP servers" to "McpServers"),
            SettingsPage.Safety to listOf("Permissions" to "Permissions", "App access" to "AppAccess", "Environment variables" to "EnvVars"),
            SettingsPage.App to listOf("Language & appearance" to "Language", "Backup & data" to "Backup", "Advanced" to "Advanced", "About Ezer" to "about"),
        )
        for ((page, expected) in rows) {
            section = page
            compose.waitForIdle()
            opened.clear()
            for ((title, _) in expected) homeRow(title).performClick()
            assertEquals(expected.map { it.second }, opened.toList())
        }
    }

    @Test
    fun missingPermissionsShowOnThePhoneRow() {
        compose.setContent {
            SettingsContent(
                status = ready, androidRelease = "14", mainModel = "m", onBack = {}, onProblem = {}, onOpenModels = {},
                permissions = "2 missing" to com.shlok.ezer.ui.components.ValueTone.Warn,
            )
        }
        compose.awaitOne("2 missing").assertIsDisplayed()
    }

    
    @Test
    fun advancedRowsOpenTheirPages() {
        val opened = mutableListOf<String>()
        compose.setContent {
            AdvancedSettingsContent(
                onBack = {}, proxy = "", onOpenProxy = { opened += "proxy" },
                sandbox = SandboxStatus.Ready(network = false), onOpenSandbox = { opened += "sandbox" },
                pluginsCount = 0, onOpenPlugins = { opened += "plugins" },
                showDeveloper = true, onOpenDeveloper = { opened += "dev" },
            )
        }
        for (t in listOf("Recovery and repair", "Environment variables", "Web search", "Phone folders", "Compatibility self-check", "Allow scripts to create scheduled tasks")) compose.onAllNodesWithText(t).assertCountEquals(0)
        for (t in listOf("Plugins", "Runtime", "Network proxy", "Developer options")) {
            scrollTo(t)
            compose.onNodeWithText(t).performClick()
        }
        assertEquals(listOf("plugins", "sandbox", "proxy", "dev"), opened)
    }

    
    @Test
    fun developerRowHiddenInRelease() {
        compose.setContent { AdvancedSettingsContent(onBack = {}, showDeveloper = false) }
        compose.onAllNodesWithText("Developer options").assertCountEquals(0)
    }

    
    @Test
    fun statusCardTurnsIntoFixPrompt() {
        val clicked = mutableListOf<Problem>()
        home(
            SystemStatus(34, BuiltinShellStatus.WirelessDebuggingOff, AccessibilityState.On, notificationsAllowed = true),
            onProblem = { clicked += it },
        )
        compose.onNodeWithText("Wireless debugging is off").assertIsDisplayed()
        compose.onAllNodesWithText("All set").assertCountEquals(0)
        compose.onNodeWithText("Needs attention").assertIsDisplayed()
        compose.awaitOne("Turn on").performClick()
        assertEquals(listOf<Problem>(Problem.PhoneHelper(BuiltinShellStatus.WirelessDebuggingOff)), clicked)
    }

    @Test
    fun noModelAndOldSystem() {
        home(SystemStatus(30, BuiltinShellStatus.Running, AccessibilityState.EnabledNotRunning, notificationsAllowed = false), mainModel = null)
        compose.onNodeWithText("Phone control unavailable").assertIsDisplayed()
        compose.onNodeWithText("Not set").assertIsDisplayed()
        compose.onNodeWithText("Not supported").assertIsDisplayed()
    }

    
    @Test
    fun operatingPaceIsOneRowOpeningItsPage() {
        var opened = 0
        compose.setContent {
            PhoneOpsScreen(ready, "14", onProblem = {}, onBack = {}, operatingPace = OperatingPace.HUMAN, onOpenPace = { opened++ })
        }
        compose.onNodeWithText("While working").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("work-pace").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Human-like").assertIsDisplayed()
        compose.onNodeWithTag("work-pace").performClick()
        assertEquals(1, opened)
    }

    
    @Test
    fun capsuleRowShowsCurrentChoice() {
        compose.setContent {
            SettingsContent(status = ready, androidRelease = "14", mainModel = "m", onBack = {}, onProblem = {}, onOpenModels = {}, summaries = SettingsRowSummaries(capsuleModeLabel = "Always"))
        }
        compose.awaitOne("Always").assertIsDisplayed()
    }

    
    @Test
    fun capsulePageOffersThreeChoices() {
        var mode by mutableStateOf(CapsuleMode.DuringTasks)
        val picked = mutableListOf<CapsuleMode>()
        compose.setContent { CapsuleScreen(mode, onMode = { picked += it; mode = it }, onBack = {}) }
        compose.awaitOne("During tasks").assertIsDisplayed()
        compose.onNodeWithText("Close").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Auto-hide at screen edge").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Hide capsule in fullscreen").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Available in Quick Settings").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Visibility after a few seconds idle", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Foreground app fills the screen", substring = true).assertDoesNotExist()
        compose.onNodeWithText("capsule disappears", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Always").performScrollTo().performClick()
        compose.onNodeWithText("Close").performScrollTo().performClick()
        assertEquals(listOf(CapsuleMode.Always, CapsuleMode.Off), picked)
        compose.onNodeWithText("Auto-hide at screen edge").assertDoesNotExist()
        compose.onNodeWithTag("capsule-idle-opacity").assertDoesNotExist()
        compose.onNodeWithText("Call Ezer without the capsule").performScrollTo().assertIsDisplayed()
    }

    
    @Test
    fun developerOptionsKeepsOnlyUnsettledSwitches() {
        val changed = mutableListOf<SpeedFlags>()
        var flags by mutableStateOf(SpeedFlags.OFF)
        compose.setContent {
            DeveloperOptionsScreen(
                flags, onSpeed = { flags = it; changed += it }, onBack = {},
                grounding = GroundingSetting("qwen-vl", verified = false), onMiniAppSelfTest = { emptyList() },
            )
        }
        compose.onNodeWithText("Experiments").assertIsDisplayed()
        compose.onNodeWithText("Vision grounding verified").assertIsDisplayed()
        for (gone in listOf("speed", "Read elements first, look at the image when needed", "Return screen changes after actions", "Chain steps when confident", "Send simple steps to the light model",
            "Follow what worked last time", "New screen element table", "Install sample mini apps")) compose.onAllNodesWithText(gone).assertCountEquals(0)
        compose.onNodeWithText("Open the target page directly").performClick()
        assertEquals(listOf(SpeedFlags(deepLinks = true)), changed)
        scrollTo("Mini app self-test")
        compose.onNodeWithText("Mini app self-test").assertIsDisplayed()
    }

    
    @Test
    fun groundingSwitchShowsOnlyWithVisionModel() {
        val toggled = mutableListOf<Boolean>()
        var grounding by mutableStateOf<GroundingSetting?>(null)
        compose.setContent {
            DeveloperOptionsScreen(SpeedFlags.OFF, onSpeed = {}, onBack = {}, grounding = grounding, onGrounding = { toggled += it })
        }
        compose.onNodeWithText(GroundingCopy.TITLE).assertDoesNotExist()
        grounding = GroundingSetting("qwen-vl-max", verified = false)
        scrollTo(GroundingCopy.TITLE)
        compose.onNodeWithText(GroundingCopy.TITLE).performClick()
        assertEquals(listOf(true), toggled)
    }

    private class Calls { var reset = 0; val network = mutableListOf<Boolean>() }

    private fun advanced(status: SandboxStatus, network: Boolean = false, isolationIssue: Boolean = false): Calls {
        val c = Calls()
        compose.setContent {
            Column {
                AdvancedSection(
                    status = status, networkAllowed = network, isolationIssue = isolationIssue, plainTitle = { it },
                    onNetworkChange = { c.network += it }, onReset = { c.reset++ },
                )
            }
        }
        return c
    }

    @Test
    fun unsupportedHidesAdvanced() {
        advanced(SandboxStatus.Unsupported("Not supported on this device (needs arm64)"))
        compose.onAllNodesWithText(SandboxCopy.NETWORK_TITLE).assertCountEquals(0)
        compose.onAllNodesWithText("Reset environment").assertCountEquals(0)
    }

    @Test
    fun advancedHasNoInstallOrSandboxWording() {
        advanced(SandboxStatus.NotInstalled)
        compose.onNodeWithText(SandboxCopy.NETWORK_TITLE).assertIsDisplayed()
        compose.onNodeWithText("Reset environment").assertIsDisplayed()
        for (t in listOf("Sandbox", "Install sandbox", "Package mirror", "Clear workspace")) compose.onAllNodesWithText(t, substring = true).assertCountEquals(0)
    }

    @Test
    fun resetAsksFirst() {
        val c = advanced(SandboxStatus.Ready(network = false))
        compose.onNodeWithText("Reset environment").performClick()
        assertEquals(0, c.reset)
        compose.onNodeWithText(SandboxCopy.RESET_BODY).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(0, c.reset)
        compose.onNodeWithText("Reset environment").performClick()
        compose.onNodeWithText("Reset").performClick()
        assertEquals(1, c.reset)
    }

    @Test
    fun isolationIssueShown() {
        advanced(SandboxStatus.Ready(network = true), network = true, isolationIssue = true)
        compose.onNodeWithText(SandboxCopy.NETWORK_SUBTITLE).assertIsDisplayed()
        compose.onNodeWithText(SandboxCopy.ISOLATION_UNAVAILABLE).assertIsDisplayed()
    }

    @Test
    fun networkToggleReportsChange() {
        val c = advanced(SandboxStatus.Ready(network = false))
        compose.onNodeWithTag("sandbox-network").performClick()
        assertTrue(c.network == listOf(true))
    }

    
    @Test
    fun usageClearsAWorkspaceOnlyAfterConfirming() {
        val usage = com.shlok.ezer.cap.sandbox.SandboxUsage(
            runtime = 300L shl 20, skills = 2L shl 20,
            workspaces = listOf(
                com.shlok.ezer.cap.sandbox.WorkspaceUsage("c-a", "a", "Track parcel", 5L shl 20, busy = true),
                com.shlok.ezer.cap.sandbox.WorkspaceUsage("c-b", "b", "Tidy spreadsheets", 1L shl 20, busy = false),
                com.shlok.ezer.cap.sandbox.WorkspaceUsage("c-gone", null, null, 1024, busy = false),
            ),
        )
        val cleared = mutableListOf<String>()
        var all = 0
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AdvancedSection(
                    status = SandboxStatus.Ready(network = false), networkAllowed = false, isolationIssue = false, plainTitle = { it },
                    onNetworkChange = {}, onReset = {}, usage = usage,
                    onClearWorkspace = { cleared += it.dirName }, onClearAll = { all++ },
                )
            }
        }
        compose.onNodeWithText(SandboxCopy.USAGE_TITLE).assertExists()
        compose.onNodeWithText("Deleted chat").assertExists()
        compose.onNodeWithText("A task is running in this chat; it can’t be cleared now").assertExists()
        compose.onNodeWithText("Track parcel").performScrollTo().performClick()
        compose.onAllNodesWithText(SandboxCopy.CLEAR).assertCountEquals(0)
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Tidy spreadsheets").performScrollTo().performClick()
        compose.onNodeWithText(SandboxCopy.clearBody(usage.workspaces[1]) { it }).assertIsDisplayed()
        assertEquals(emptyList<String>(), cleared)
        compose.onNodeWithText(SandboxCopy.CLEAR).performClick()
        assertEquals(listOf("c-b"), cleared)
        compose.onNodeWithText(SandboxCopy.CLEAR_ALL).performScrollTo().performClick()
        compose.onNodeWithText(SandboxCopy.CLEAR_ALL_BODY).assertIsDisplayed()
        compose.onNodeWithText(SandboxCopy.CLEAR).performClick()
        assertEquals(1, all)
    }

    
    @Test
    fun phoneOpsOmitsRedundantSubtitles() {
        compose.setContent { PhoneOpsScreen(ready, "14", onProblem = {}, onBack = {}) }
        compose.onAllNodesWithText("read and operate", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("after changing phone settings", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("change").assertCountEquals(0)
        compose.onAllNodesWithText("Android 14").assertCountEquals(0)
    }

    
    @Test
    fun phoneOpsShowsStatusConnectionSplashAndFolders() {
        var opened = 0
        var status by mutableStateOf(
            ready.copy(shizuku = ShizukuPlatformState(installed = false, running = false, permissionGranted = false), wirelessPaired = true),
        )
        compose.setContent {
            PhoneOpsScreen(
                status, "14", onProblem = { opened += 1000 }, onBack = {},
                onRepair = { opened++ }, usbCommand = "adb shell sh /x",
                onGrantShizuku = { opened += 100 }, onOpenShizukuGuide = { opened += 10 },
                splashSkip = true, onSplashSkip = {}, folders = listOf("Download"), onOpenFolders = { opened += 10000 },
                blockedApps = 2, onOpenAppAccess = { opened += 100000 },
                onOpenSelfCheck = { opened += 1000000 },
            )
        }
        compose.onNodeWithText("Ezer can use this phone").assertIsDisplayed()
        for (gone in listOf("Accessibility service", "Phone data", "Advanced settings", "Stay online", "Disconnect and revoke access", "Ready")) {
            compose.onAllNodesWithText(gone).assertCountEquals(0)
        }
        compose.onAllNodesWithTag("phone-wireless").assertCountEquals(0)
        compose.onNodeWithTag("phone-connection").performScrollTo().performClick()
        compose.onNodeWithTag("phone-wireless").performScrollTo().performClick()
        compose.onNodeWithTag("phone-shizuku-status").performScrollTo().performClick()
        compose.onAllNodesWithTag("helper-start-root").assertCountEquals(0)
        compose.onNodeWithTag("helper-start-usb").performScrollTo().performClick()
        compose.onNodeWithText("adb shell sh /x").assertExists()
        compose.onNodeWithText("Skip splash ads").performScrollTo().assertExists()
        compose.onNodeWithText("1 folders").performScrollTo().assertExists()
        compose.onNodeWithTag("phone-folders").performScrollTo().performClick()
        compose.onNodeWithText("2 blocked").performScrollTo().assertExists()
        compose.onNodeWithTag("phone-app-access").performScrollTo().performClick()
        compose.onNodeWithTag("phone-self-check").performScrollTo().performClick()
        assertEquals(1110011, opened)
        status = status.copy(shizuku = ShizukuPlatformState(installed = true, running = true, permissionGranted = false))
        compose.onNodeWithText("Running · Permission needed", substring = true).assertExists()
        compose.onAllNodesWithTag("helper-start-prefer").assertCountEquals(0)
        compose.onNodeWithTag("phone-shizuku-status").performScrollTo().performClick()
        assertEquals(1110111, opened)
        status = ready.copy(accessibility = AccessibilityState.Off)
        compose.onAllNodesWithText("Ezer can use this phone").assertCountEquals(0)
        compose.onNodeWithTag("phone-ops-status").performScrollTo().assertIsDisplayed()
    }

    
    @Test
    fun permissionsPageListsBothGroups() {
        compose.setContent { PermissionsScreen(ready, onBack = {}) }
        for (tag in listOf("perm-notifications", "perm-battery", "perm-exactalarm", "perm-notificationaccess", "perm-phone", "perm-contacts")) {
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
    }

    
    @Test
    fun connectionOpensWhenHelperIsDown() {
        compose.setContent {
            PhoneOpsScreen(ready.copy(builtinShell = BuiltinShellStatus.WirelessDebuggingOff), "14", onProblem = {}, onBack = {}, rootPresent = true)
        }
        compose.onNodeWithTag("phone-wireless").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("helper-start-root").performScrollTo().assertIsDisplayed()
    }

    
    @Test
    fun workRowsLiveInPhoneOps() {
        var status by mutableStateOf(ready)
        compose.setContent {
            PhoneOpsScreen(status, "14", onProblem = {}, onBack = {}, blockedApps = 0, operatingPace = OperatingPace.FAST, pocketAvailable = true)
        }
        for (t in listOf("Keep screen on", "Mute the app being operated", "Operate the phone for several tasks at once", "Step limit per task", "Lock screen when a task finishes", "Token budget per task", "Autonomous mode", "Pocket mode")) {
            compose.onAllNodesWithText(t).assertCountEquals(0)
        }
        compose.onNodeWithTag("work-pace").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("In a pocket, the screen goes black to prevent accidental touches", substring = true).performScrollTo().assertIsDisplayed()
        status = ready.copy(sdkInt = 30)
        compose.onAllNodesWithText("While working").assertCountEquals(0)
        compose.onAllNodesWithTag("work-pace").assertCountEquals(0)
    }

    
    @Test
    fun capsuleOmitsSliderDetails() {
        compose.setContent { CapsuleScreen(CapsuleMode.DuringTasks, onMode = {}, onBack = {}) }
        compose.onAllNodesWithText("after a few seconds idle", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Overall scale", substring = true).assertCountEquals(0)
        compose.onNodeWithText("During tasks").assertIsDisplayed()
    }

    
    @Test
    fun webSearchRowIsNotOnHome() {
        compose.setContent {
            SettingsContent(status = ready, androidRelease = "14", mainModel = "DeepSeek", onBack = {}, onProblem = {}, onOpenModels = {})
        }
        compose.onNodeWithText("Web search").assertDoesNotExist()
    }

    
    @Test
    fun webSearchPageSavesOnlyWhatIsComplete() {
        val saved = mutableListOf<WebSearchConfig>()
        compose.setContent { WebSearchScreen(WebSearchConfig(), onSave = { saved += it }, onBack = {}) }
        compose.onAllNodesWithText("Jina").assertCountEquals(0)
        compose.onNodeWithTag("web-search-enabled").performClick()
        compose.waitForIdle()
        assertEquals(true, saved.last().enabled)
        compose.onNodeWithTag("web-search-provider-jina").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Jina needs an API key to work.").performScrollTo().assertIsDisplayed()
        assertEquals(WebSearchProvider.You, saved.last().provider)
        compose.onNodeWithTag("web-search-key").performScrollTo().performTextInput("k1")
        compose.waitForIdle()
        assertEquals(WebSearchProvider.Jina, saved.last().provider)
        assertEquals("k1", saved.last().current.apiKey)
    }
}

