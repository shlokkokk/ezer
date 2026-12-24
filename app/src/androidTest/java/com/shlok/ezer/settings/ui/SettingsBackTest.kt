package com.shlok.ezer.settings.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.settings.KeyCipher
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.SystemStatus
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsBackTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val tmp = TemporaryFolder()

    private val status = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)

    
    private fun settings(openPage: SettingsPage? = null) {
        val store = ProviderStore(tmp.root, TrivialCipher())
        compose.setContent {
            SettingsScreen(store, status, androidRelease = "14", onFix = {}, onBack = {}, onOpenModels = {}, openPage = openPage)
        }
    }

    
    private fun open(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()
    }

    @Test
    fun pluginBackReturnsToAdvanced() {
        settings()
        open("App")
        open("Advanced")
        open("Plugins")
        compose.onNodeWithText("Install plugin").assertIsDisplayed()

        Espresso.pressBack()
        compose.onNodeWithText("Install plugin").assertDoesNotExist()
        compose.onNodeWithText("Advanced").assertIsDisplayed()
    }

    @Test
    fun screenOffSettingsLiveInPhoneOpsOnly() {
        settings(openPage = SettingsPage.PhoneOps)
        compose.onNodeWithText("Screen off and locked").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Wake and unlock").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Battery usage").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Exact alarms").performScrollTo().assertIsDisplayed()
    }

    private class TrivialCipher : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(data: ByteArray) = data
    }
}
