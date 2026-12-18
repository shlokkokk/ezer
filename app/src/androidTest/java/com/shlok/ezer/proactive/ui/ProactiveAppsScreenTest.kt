package com.shlok.ezer.proactive.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.EnglishUi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProactiveAppsScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()
    @get:Rule val compose = createComposeRule()

    private val apps = listOf("a.whatsapp" to "WhatsApp", "a.sms" to "Messages", "a.mail" to "Email", "a.gmail" to "Gmail", "a.map" to "Maps")
    private val allowed = mutableStateOf(setOf("a.sms", "a.mail"))
    private val changes = mutableListOf<Pair<String, Boolean>>()

    private fun show() {
        compose.setContent {
            ProactiveAppsScreen(
                apps, allowed.value, auto = false, unreadable = false, unsaved = false,
                onReading = { pkg, on -> changes += pkg to on; allowed.value = if (on) allowed.value + pkg else allowed.value - pkg },
                onBack = {},
            )
        }
    }

    @Test fun togglingKeepsTheRowInItsGroup() {
        show()
        compose.onNodeWithText("Reading · 2").assertExists()
        compose.onNodeWithText("Other apps · 3").assertExists()
        compose.onNodeWithTag("proactive-app-a.sms").assertIsSelected().performClick()
        compose.onNodeWithTag("proactive-app-a.sms").assertIsNotSelected()
        compose.onNodeWithText("Reading · 2").assertExists()
        compose.onNodeWithTag("proactive-app-a.sms").performClick().assertIsSelected()
        assertEquals(listOf("a.sms" to false, "a.sms" to true), changes)
    }

    @Test fun othersHaveNoSelectAll() {
        show()
        compose.onNodeWithText("Other apps · 3").assertExists()
        compose.onNodeWithTag("proactive-apps-others-action").assertDoesNotExist()
        compose.onNodeWithText("Select all").assertDoesNotExist()
    }

    @Test fun deselectAllAsksFirst() {
        show()
        compose.onNodeWithTag("proactive-apps-reading-action").performClick()
        compose.onNodeWithText("Stop reading these 2 apps?").assertExists()
        assertEquals(emptyList<Pair<String, Boolean>>(), changes)
        compose.onNodeWithTag("proactive-apps-none-confirm").performClick()
        assertEquals(setOf("a.sms" to false, "a.mail" to false), changes.toSet())
    }
}
