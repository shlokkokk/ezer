package com.shlok.ezer.task.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.assertForEveryone
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class PlanListTest {
    @get:Rule val compose = createComposeRule()
    private val zone = ZoneId.systemDefault()
    private val now = LocalDate.now().atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
    private fun at(hour: Int) = LocalDate.now().atTime(hour, 30).atZone(zone).toInstant().toEpochMilli()
    private val news = TriggerDefinition("a", "chat", "Read the news and send me the three things that matter", at(9))
    private val water = TriggerDefinition("b", "chat", "Water the plants", at(18), calendarTime = "18:30", calendarZone = zone.id, reminderText = "Water the plants")
    private val old = TriggerDefinition("c", "chat", "Compare the prices", at(7), enabled = false)
    private val done = mutableListOf<String>()

    private fun show(on: List<TriggerDefinition>, off: List<TriggerDefinition>, look: GalleryLook = GalleryLook()) = compose.setContent {
        GalleryFrame(look) {
            Page("Scheduled tasks", onBack = {}) {
                PlanList(on, off, emptyList(), now, { it.goal }, { null }, { done += "open ${it.id}" }, { p, e -> done += "${p.id} $e" }, { done += "new" }, use24Hour = false)
            }
        }
    }

    private fun look(name: String) { compose.waitForIdle(); compose.onRoot().captureRoboImage(File("build/looks/$name.png")) }

    @Test fun whatRunsNextStandsOnTop() {
        show(listOf(water, news), listOf(old))
        look("list")
        compose.assertForEveryone()
        compose.onNodeWithText("Every day 6:30", substring = true).assertExists()
        compose.onNodeWithTag("plans-next").assertTextContains("9:30", substring = true).performClick()
        assertEquals(listOf("open a"), done)
    }

    @Test fun atNightInLargeText() {
        show(listOf(news, water), listOf(old), GalleryLook(dark = true, largeText = true))
        look("list-dark-large")
        compose.assertForEveryone()
    }

    @Test fun anEmptyListOffersTheFirstOne() {
        show(emptyList(), emptyList())
        look("list-empty")
        compose.assertForEveryone()
        compose.onNodeWithTag("plans-first").performClick()
        assertEquals(listOf("new"), done)
    }

    @Test fun theCardTakesTheColourOfItsHour() {
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                Column { for (h in listOf(9, 14, 19, 23)) PlanList(listOf(news.copy(nextAtMs = at(h))), emptyList(), emptyList(), now, { it.goal }, { null }, {}, { _, _ -> }, {}, use24Hour = false) }
            }
        }
        look("list-hours")
    }
}
