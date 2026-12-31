package com.shlok.ezer.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PulseAndRollTest {
    @get:Rule val compose = createComposeRule()

    private var on by mutableStateOf(true)
    private var number by mutableStateOf(1_999L)
    private lateinit var pulse: State<Float>

    @Test
    fun theAlertPulsesAFewTimesAndThenRests() {
        compose.mainClock.autoAdvance = false
        compose.setContent { EzerTheme(dark = false) { pulse = rememberPulse(on) } }
        compose.mainClock.advanceTimeBy(700)
        assertTrue("${pulse.value}", pulse.value < 0.3f)
        // The clock only stands still once nothing moves any more.
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(1f, pulse.value)
    }

    @Test
    fun aNumberIsReadAsOneTextBeforeAndAfterItRolls() {
        compose.setContent { EzerTheme(dark = false) { RollingText("$number", number, EzerType.Title, Color.Black) } }
        compose.onNodeWithText("1999").assertExists()
        compose.runOnUiThread { number = 20_001 }
        Snapshot.sendApplyNotifications()
        compose.waitForIdle()
        compose.onNodeWithText("20001").assertExists()
    }

    @Test
    fun whatStandsNextToTheNumberStaysWhereItIs() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            EzerTheme(dark = false) {
                Row {
                    RollingText("$number", number, EzerType.Clock, Color.Black, Modifier.alignByBaseline())
                    Text("PM", Modifier.alignByBaseline(), style = EzerType.Body)
                }
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        fun top() = compose.onNodeWithText("PM").fetchSemanticsNode().positionInRoot.y
        val before = top()
        assertTrue("on the line of the number, not at its top: $before", before > 0f)
        compose.runOnUiThread { number = 2_000 }
        Snapshot.sendApplyNotifications()
        repeat(20) {
            compose.mainClock.advanceTimeByFrame()
            assertEquals(before, top())
        }
    }

    @Test
    fun reducedMotionShowsThePlainNumber() {
        compose.setContent { EzerTheme(dark = false, reduceMotion = true) { RollingText("$number", number, EzerType.Title, Color.Black) } }
        compose.onNodeWithText("1999").assertExists()
    }
}
