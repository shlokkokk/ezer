package com.shlok.ezer.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.ui.theme.EzerTheme
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
class TapRecorderTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val heard = CopyOnWriteArrayList<String>()

    @Before fun record() {
        EzerLog.detailed = true
        EzerLog.listener = { heard += it.substringAfter("I/") }
    }

    @After fun stop() {
        EzerLog.detailed = false
        EzerLog.listener = null
    }

    private fun under(tag: String): String {
        val at = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInWindow.center
        return compose.runOnIdle { TapRecorder.under(compose.activity.window.decorView, at) }
    }

    @Test fun namesWhatIsUnderTheFingerButNeverWhatWasTyped() {
        compose.setContent {
            EzerTheme(dark = false) {
                Column {
                    EzerButton("Save it", {}, Modifier.testTag("save"))
                    ListRow(null, "Dark mode", first = true) { EzerSwitch(true, {}, Modifier.testTag("dark")) }
                    EzerTextField("my secret words", {}, Modifier.testTag("field"))
                    EzerButton("7", {}, Modifier.testTag("key"))
                }
            }
        }
        assertTrue(under("save"), "\"Save it\"" in under("save"))
        assertTrue(under("dark"), "Dark mode" in under("dark") && "it was On" in under("dark"))
        assertTrue(under("field"), under("field").startsWith("a text field"))
        assertFalse(under("field"), "secret" in under("field"))
        assertFalse(under("key"), "\"7\"" in under("key"))
        assertEquals("nothing that reacts", compose.runOnIdle { TapRecorder.under(compose.activity.window.decorView, Offset(1f, 1_270f)) })
    }

    @Test fun aMenuIsRecordedAndStillWorks() {
        var picked by mutableStateOf(false)
        compose.setContent {
            EzerTheme(dark = false) { EzerMenu(true, {}) { DropdownMenuItem({ Text("Rename") }, { picked = true }) } }
        }
        compose.onNodeWithText("Rename").performClick()
        compose.runOnIdle { assertTrue(picked) }
        assertTrue(heard.toString(), heard.any { it.startsWith("${TapRecorder.TAG}: tapped") && "\"Rename\"" in it })
    }

    @Test fun aWindowIsWatchedOnceAndNotAtAllInOtherBuilds() {
        compose.runOnIdle {
            val window = compose.activity.window
            TapRecorder.watch(window)
            val watched = window.callback
            TapRecorder.watch(window)
            assertTrue(watched === window.callback && watched !== compose.activity)
            window.callback = compose.activity
            EzerLog.detailed = false
            TapRecorder.watch(window)
            assertTrue(window.callback === compose.activity)
        }
    }
}
