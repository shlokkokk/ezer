package com.shlok.ezer.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.assertForEveryone
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every settings section with text at 200 %, right to left, and on a narrow and a wide window. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class SettingsForEveryoneTest(private val name: String) {
    @get:Rule val compose = createComposeRule()

    private fun show(look: GalleryLook) {
        compose.setContent {
            GalleryFrame(look) { Box(Modifier.fillMaxSize().background(EzerTheme.colors.bg)) { PAGES.getValue(name)() } }
        }
        compose.waitForIdle()
    }

    private fun check() = compose.assertForEveryone(*MODEL_NAMES)

    @Test fun largeText() { show(GalleryLook(largeText = true)); check() }

    @Test fun rightToLeft() { show(GalleryLook(rightToLeft = true)); check() }

    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp-notnight-xhdpi")
    fun smallPhoneWithLargeText() { show(GalleryLook(largeText = true)); check() }

    @Test @Config(qualifiers = "en-rUS-w1000dp-h700dp-land-notnight-xhdpi")
    fun tablet() { show(GalleryLook()); check() }

    companion object {
        /** Names from outside may end in dots. */
        private val MODEL_NAMES = arrayOf("DeepSeek V3", "gemini-3-flash-tts")
        private val status = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.Off, notificationsAllowed = true)
        private val summaries = SettingsRowSummaries(
            connectedChannels = 1, computerAccess = false, mcpServersCount = 2, memoryCount = 12, skillsCount = 3, capsuleModeLabel = "During tasks",
            aboutTrailing = { RowValue("0.2.0 available", ValueTone.Plain) },
        )
        private val tools = AppToolRows(proxy = "", sandbox = com.shlok.ezer.core.sandbox.SandboxStatus.Ready(network = false), pluginsCount = 2, developer = true)

        private val PAGES: Map<String, @Composable () -> Unit> = mapOf(
            "home" to {
                SettingsContent(
                    status = status, androidRelease = "14", mainModel = "DeepSeek V3", onBack = {}, onProblem = {}, onOpenModels = {}, onOpenSection = {},
                    permissions = null, summaries = summaries, updateVersion = "0.2.0",
                )
            },
            "assistant" to { AssistantSettings(summaries, onBack = {}, onOpenPage = {}, onOpenPersonas = {}, onOpenMemory = {}, onOpenSkills = {}) },
            "voice" to { VoiceCallsSettings(onBack = {}, onOpen = {}, values = VoiceChoices("This phone", "gemini-3-flash-tts", "Step by step")) },
            "connections" to { ConnectionsSettings(summaries, onBack = {}, onOpenPage = {}) },
            "safety" to { SafetySettings("Notifications: off" to ValueTone.Warn, blockedApps = 2, onBack = {}, onOpenPage = {}) },
            "app" to { AppSettings(summaries, "English", onBack = {}, onOpenPage = {}, onOpenAbout = {}, tools = tools, onOpenProxy = {}) },
        )

        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun pages(): List<Array<Any>> = PAGES.keys.map { arrayOf(it) }
    }
}
