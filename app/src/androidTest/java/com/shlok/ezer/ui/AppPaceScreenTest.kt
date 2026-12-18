package com.shlok.ezer.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.core.cap.phone.OperatingPace
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.ui.AppPaceScreen
import com.shlok.ezer.ui.components.PlainListTheme
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AppPaceScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()
    @get:Rule val compose = createComposeRule()

    private val createdPrefs = mutableListOf<String>()
    private val globalPicked = mutableListOf<OperatingPace>()

    private fun testFlags(initial: Map<String, OperatingPace> = emptyMap()): FeatureFlags {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "app_pace_ui_test_${UUID.randomUUID()}"
        createdPrefs.add(name)
        return FeatureFlags(context.getSharedPreferences(name, Context.MODE_PRIVATE)).also {
            it.setAppPaceOverrides(initial)
        }
    }

    @After
    fun tearDown() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        createdPrefs.forEach { context.deleteSharedPreferences(it) }
        createdPrefs.clear()
    }

    private fun show(flags: FeatureFlags, loadApps: suspend () -> List<Pair<String, String>>) {
        compose.setContent {
            EzerTheme { PlainListTheme { AppPaceScreen(OperatingPace.FAST, onGlobal = { globalPicked += it }, flags, onBack = {}, loadApps = loadApps) } }
        }
    }

    
    @Test
    fun globalPaceIsOneChoiceOfThreeOnTop() {
        show(testFlags()) { emptyList() }
        compose.onNodeWithText("All apps").assertIsDisplayed()
        compose.onNodeWithTag("pace-global-human").performClick()
        compose.onNodeWithTag("pace-global-fast").performClick()
        assertEquals(listOf(OperatingPace.HUMAN, OperatingPace.FAST), globalPicked)
    }

    
    @Test
    fun listsInstalledAppsOnly() {
        val flags = testFlags(mapOf("com.example.alpha" to OperatingPace.HUMAN, "com.example.gone" to OperatingPace.HUMAN))
        val gate = CompletableDeferred<List<Pair<String, String>>>()
        show(flags) { gate.await() }
        compose.onNodeWithTag("app-pace-loading").assertIsDisplayed()

        gate.complete(listOf("com.example.alpha" to "AlphaApp", "com.example.zeta" to "ZetaApp"))
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("app-pace-row-com.example.zeta").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Set per app · 1").assertIsDisplayed()
        compose.onNodeWithTag("app-pace-row-com.example.alpha").assertIsDisplayed()
        compose.onNodeWithText("Other apps · follow global (Fast)").assertIsDisplayed()
        compose.onNodeWithTag("app-pace-row-com.example.gone").assertDoesNotExist()
    }

    
    @Test
    fun pickingAPaceSavesAndFollowGlobalRemoves() {
        val flags = testFlags(emptyMap())
        show(flags) { listOf("com.example.alpha" to "AlphaApp") }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("app-pace-row-com.example.alpha").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithTag("app-pace-row-com.example.alpha").performClick()
        compose.onNodeWithTag("app-pace-option-human").performClick()
        compose.waitUntil(5_000) { flags.appPaceOverrides() == mapOf("com.example.alpha" to OperatingPace.HUMAN) }

        compose.onNodeWithTag("app-pace-row-com.example.alpha").performClick()
        compose.onNodeWithTag("app-pace-option-global").performClick()
        compose.waitUntil(5_000) { flags.appPaceOverrides().isEmpty() }
    }

    
    @Test
    fun searchFiltersByName() {
        val flags = testFlags(emptyMap())
        show(flags) { listOf("com.example.alpha" to "AlphaApp", "com.example.zeta" to "ZetaApp") }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("app-pace-row-com.example.zeta").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("app-pace-search").performTextInput("Alpha")
        compose.waitForIdle()
        compose.onNodeWithTag("app-pace-row-com.example.zeta").assertDoesNotExist()
        compose.onNodeWithTag("app-pace-row-com.example.alpha").assertIsDisplayed()
    }
}
