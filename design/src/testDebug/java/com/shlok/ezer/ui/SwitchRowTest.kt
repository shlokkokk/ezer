package com.shlok.ezer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SwitchRowTest {
    @get:Rule val compose = createComposeRule()

    private var on by mutableStateOf(false)
    private var enabled by mutableStateOf(true)
    private var saves = true
    private var opened = 0
    private var drawn = 0

    private fun row(opens: Boolean = false) = compose.setContent {
        EzerTheme {
            Column {
                ListRow(null, "Use mirrors", onClick = if (opens) ({ opened++ }) else null) {
                    SideEffect { drawn++ }
                    EzerSwitch(on, { if (saves) on = it }, Modifier.testTag("mirrors"), enabled = enabled)
                }
            }
        }
    }

    @Test fun theWholeRowIsTheSwitch() {
        row()
        compose.onNodeWithText("Use mirrors").assertIsOff().assertHeightIsAtLeast(48.dp).performClick().assertIsOn()
        assertTrue(on)
        compose.onAllNodes(isToggleable()).assertCountEquals(1)
        compose.onNodeWithTag("mirrors").assertIsOn().performClick()
        assertTrue(!on)
    }

    @Test fun aRowThatOpensSomethingKeepsTwoTargets() {
        row(opens = true)
        compose.onNodeWithText("Use mirrors").performClick()
        assertEquals(1, opened)
        assertTrue(!on)
        compose.onNodeWithTag("mirrors").performClick().assertIsOn()
        assertEquals(1, opened)
    }

    @Test fun aSwitchThatCannotBeSavedShowsTheRealState() {
        saves = false
        row()
        compose.onNodeWithText("Use mirrors").performClick().assertIsOff()
    }

    @Test fun aDisabledSwitchDisablesItsRow() {
        enabled = false
        row()
        compose.onNodeWithText("Use mirrors").assertIsNotEnabled().performClick()
        assertTrue(!on)
        enabled = true
        compose.onNodeWithText("Use mirrors").performClick().assertIsOn()
    }

    @Test fun draggingTheThumbToTheOtherEndFlipsIt() {
        row(opens = true)
        compose.onNodeWithTag("mirrors").performTouchInput { swipeRight() }
        assertTrue(on)
        assertEquals(0, opened)
    }

    @Test fun aRowWithoutASwitchIsNotATarget() {
        compose.setContent { EzerTheme { ListRow(null, "Version") } }
        compose.onNode(hasText("Version")).assertHasNoClickAction()
    }

    @Test fun joiningRowAndSwitchSettlesAtOnce() {
        row()
        compose.waitForIdle()
        val before = drawn
        on = true
        compose.waitForIdle()
        assertTrue("drawn ${drawn - before} times for one change", drawn - before <= 2)
    }
}
