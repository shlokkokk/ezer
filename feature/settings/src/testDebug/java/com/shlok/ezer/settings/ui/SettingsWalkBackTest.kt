package com.shlok.ezer.settings.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.shlok.ezer.ui.components.NavSlide
import com.shlok.ezer.ui.components.rememberPageStates
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A shell as small as possible, with the real memory of the settings in it. Opens what the search found and goes back with the back key. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsWalkBackTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var stack by mutableStateOf(listOf("settings"))
    private lateinit var open: (SettingsDestination) -> Unit
    private var settingsPage: SettingsPage? = null

    private fun show() = compose.setContent {
        EzerTheme(dark = false) {
            NavSlide(stack, depth = { it.size }, states = rememberPageStates(), pageKey = { it.last() }) { shown ->
                if (stack.size > 1) BackHandler { stack = stack.dropLast(1) }
                if (shown.last() == "settings") {
                    val place = rememberSettingsPlace(null)
                    open = { found ->
                        val way = found.way()
                        place.follow(way)
                        stack = stack + way.routes.map { it.toString() }
                    }
                    BackHandler(place.trail.pages.size > 1) { place.trail = place.trail.back()!! }
                    settingsPage = place.trail.page
                    Text(place.trail.page.name)
                } else Text(shown.last())
            }
        }
    }

    private fun here(): String = compose.runOnIdle { if (stack.size > 1) stack.last() else settingsPage!!.name }

    /** Every place passed on the way back, the opened one first. */
    private fun walkBack(found: SettingsDestination): List<String> {
        compose.runOnIdle { open(found) }
        val passed = mutableListOf(here())
        while (passed.last() != "Home") {
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            passed += here()
        }
        return passed
    }

    @Test fun fourPagesDeepIsFourPagesBack() {
        show()
        assertEquals(listOf("Telegram", "MessagingChannels", "Connections", "Home"), walkBack(SettingsDestination.Page(SettingsPage.Telegram)))
    }

    @Test fun pagesOfOtherFeaturesLeadBackThroughTheSettings() {
        show()
        val think = SettingsRoute.ModelRoute(SettingsModelRoute.CallThink).toString()
        val mode = SettingsRoute.ModelRoute(SettingsModelRoute.CallMode).toString()
        assertEquals(listOf(think, mode, "VoiceCalls", "Home"), walkBack(SettingsDestination.ModelRoute(SettingsModelRoute.CallThink)))
        // And again, with nothing left over from the first time.
        assertEquals(listOf(SettingsRoute.About.toString(), "App", "Home"), walkBack(SettingsDestination.About))
        assertEquals(listOf(SettingsRoute.Plans.toString(), "Home"), walkBack(SettingsDestination.Plans))
    }

    @Test fun turningBackWhileThePageIsStillComingInWorksToo() {
        show()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { open(SettingsDestination.About) }
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(64)
        compose.runOnUiThread { stack = listOf("settings") }
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals("App", here())
    }

    @Test fun theWayBackSurvivesTheAppBeingPutAway() {
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        var place: SettingsPlace? = null
        restore.setContent { place = rememberSettingsPlace(null) }
        compose.runOnIdle { place!!.follow(SettingsDestination.Memory.way()) }
        restore.emulateSavedInstanceStateRestore()
        compose.runOnIdle { assertEquals(listOf(SettingsPage.Home, SettingsPage.Assistant), place!!.trail.pages) }
    }
}
