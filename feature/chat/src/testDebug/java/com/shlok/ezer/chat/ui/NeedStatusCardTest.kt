package com.shlok.ezer.chat.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.takeover.Takeover
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A task that waits for the user is not thrown away by one tap. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NeedStatusCardTest {
    @get:Rule val compose = createComposeRule()

    private var cancelled = 0
    private var resumed = 0
    private val ops = NeedOps({ cancelled++ }, { resumed++ }, {}, {}, {}, {}, {}, {})

    @Test fun cancelAsksAndNamesTheTask() {
        compose.setContent { EzerTheme(dark = false) { NeedStatusCard(ExchangeStatus.Paused("No network", resumable = true), Takeover.Stage.None, ops, "Book a table") } }
        compose.onNodeWithText("Cancel task").performClick()
        compose.onNodeWithText("“Book a table”", substring = true).assertExists()
        assertEquals(0, cancelled)
        compose.onNodeWithText("Stop task").performClick()
        assertEquals(1, cancelled)
    }

    @Test fun goingOnDoesNotAsk() {
        compose.setContent { EzerTheme(dark = false) { NeedStatusCard(ExchangeStatus.Paused("No network", resumable = true), Takeover.Stage.None, ops, "Book a table") } }
        compose.onNodeWithText("Continue").performClick()
        assertEquals(1, resumed)
    }
}
