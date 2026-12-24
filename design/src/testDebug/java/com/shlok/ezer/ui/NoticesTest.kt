package com.shlok.ezer.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import com.shlok.ezer.ui.components.EzerNoticeHost
import com.shlok.ezer.ui.components.NoticeQueue
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NoticesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var hosted by mutableStateOf(true)

    @Before fun page() {
        compose.setContent { EzerTheme { Box(Modifier.fillMaxSize()) { if (hosted) EzerNoticeHost() } } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun show(text: String, long: Boolean = false) {
        compose.runOnUiThread { compose.activity.showNotice(text, long) }
        settle()
    }

    private fun settle() = repeat(3) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
    }

    private fun onScreen(text: String) = compose.onNodeWithTag("notice").assertTextEquals(text)

    private fun gone() = compose.onAllNodesWithTag("notice").assertCountEquals(0)

    @Test fun aNoticeShowsAndLeavesByItself() {
        show("Copied")
        onScreen("Copied")
        compose.mainClock.advanceTimeBy(2_000)
        onScreen("Copied")
        compose.mainClock.advanceTimeBy(1_000)
        gone()
        assertNull("not shown twice", ShadowToast.getLatestToast())
    }

    @Test fun noticesWaitForEachOther() {
        show("first", long = true)
        show("second")
        onScreen("first")
        compose.mainClock.advanceTimeBy(1_700)
        onScreen("second")
        compose.mainClock.advanceTimeBy(3_000)
        gone()
    }

    @Test fun theSameNoticeAgainDoesNotPileUp() {
        repeat(5) { show("Copied") }
        onScreen("Copied")
        compose.mainClock.advanceTimeBy(3_000)
        gone()
    }

    @Test fun withoutAHostItIsAToast() {
        compose.runOnUiThread { hosted = false }
        settle()
        show("Saved")
        gone()
        assertEquals("Saved", ShadowToast.getTextOfLatestToast())
    }

    @Test fun outsideAnActivityItIsAToast() {
        compose.runOnUiThread { compose.activity.applicationContext.showNotice("Saved") }
        assertEquals("Saved", ShadowToast.getTextOfLatestToast())
        gone()
    }

    @Test fun leavingThePageHandsTheNoticeToTheSystem() {
        show("Deleted")
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals("Deleted", ShadowToast.getTextOfLatestToast())
    }

    @Test fun turningThePhoneKeepsTheNotice() {
        show("Copied")
        compose.activityRule.scenario.recreate()
        assertNull("still waiting for the new page", ShadowToast.getLatestToast())
        compose.runOnUiThread { assertEquals("Copied", ViewModelProvider(compose.activity)[NoticeQueue::class.java].current?.text) }
    }
}
