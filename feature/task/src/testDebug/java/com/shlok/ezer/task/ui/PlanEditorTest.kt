package com.shlok.ezer.task.ui

import android.content.pm.ApplicationInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.engine.trigger.formatPlanEditorTime
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.core.trigger.PlanRepeat
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.assertForEveryone
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The whole editor. Its last line names the time that is left, so its pictures go to the build folder and are not compared. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h1000dp-notnight-xhdpi")
class PlanEditorTest {
    @get:Rule val compose = createComposeRule()
    private val saved = mutableListOf<TriggerDefinition>()
    private val nora = Person("Nora", listOf("+91 98765 43210"), "1")
    private val leo = Person("Leo", listOf("+91 91234 56789"), "2")

    private fun draft(repeat: PlanRepeat = PlanRepeat.Once) = PlanDraft(
        "Send the news", repeat = repeat, zone = ZoneId.systemDefault().id, weekdays = setOf(1, 3),
        firstAt = formatPlanEditorTime(LocalDateTime.now().plusDays(1).withHour(9).withMinute(30).withSecond(0).withNano(0)),
    )

    private fun show(draft: PlanDraft, look: GalleryLook = GalleryLook()) = compose.setContent {
        GalleryFrame(look) { Box { PlanEditorDialog(null, "chat", onDismiss = {}, onSave = saved::add, initialDraft = draft, use24Hour = false, asksFirst = true) } }
    }

    private fun look(name: String) {
        compose.waitForIdle()
        compose.onNode(isRoot() and hasAnyDescendant(hasTestTag("plan-editor-save"))).captureRoboImage(File("build/looks/$name.png"))
    }

    @Test fun onceIsReadAtAGlanceAndSavedFromTheBar() {
        show(draft())
        look("plan-once")
        compose.assertForEveryone()
        compose.onNodeWithTag("plan-editor-first-time-pick").assertTextContains("9:30", substring = true)
        compose.onNodeWithTag("plan-editor-next").assertIsDisplayed()
        compose.onNodeWithTag("plan-editor-save").performClick()
        assertEquals("Send the news", saved.single().goal)
    }

    @Test fun theDaysOfTheWeekAreChosenInOneRow() {
        show(draft(PlanRepeat.Weekly))
        look("plan-weekly")
        compose.assertForEveryone()
        compose.onNodeWithTag("plan-editor-weekday-1").assertIsOn().performClick().assertIsOff()
        compose.onNodeWithTag("plan-editor-weekday-7").performClick()
        compose.onNodeWithTag("plan-editor-save").performClick()
        assertEquals(setOf(3, 7), saved.single().calendarDays.map { it }.toSet())
    }

    @Test fun moreOptionsOpenInPlace() {
        show(draft(PlanRepeat.Interval), GalleryLook(dark = true))
        compose.onNodeWithTag("plan-editor-more").performScrollTo().performClick()
        look("plan-more-dark")
        compose.assertForEveryone()
        compose.onNodeWithTag("plan-editor-condition-toggle").performScrollTo().performClick()
        compose.onNodeWithTag("plan-editor-condition").performScrollTo().performTextInput("it rains")
        compose.onNodeWithTag("plan-editor-save").performClick()
        assertEquals("it rains", saved.single().conditionGoal)
    }

    @Test fun nothingIsCutInLargeTextFromRightToLeft() {
        // A window reads these from the phone, not from what stands around it.
        RuntimeEnvironment.getApplication().applicationInfo.flags = RuntimeEnvironment.getApplication().applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
        RuntimeEnvironment.setFontScale(2f)
        show(draft(PlanRepeat.Weekly), GalleryLook(rightToLeft = true))
        look("plan-large-rtl")
        compose.assertForEveryone()
    }

    @Test fun whatIsWrongStandsBesideTheButton() {
        show(draft().copy(content = ""))
        compose.onNodeWithTag("plan-editor-save").performClick()
        compose.onNodeWithTag("plan-editor-error").assertIsDisplayed()
        assertTrue(saved.isEmpty())
    }

    @Test fun everyoneOnThePlanMayBeCalledWithoutAsking() {
        show(draft().copy(people = listOf(nora, leo)))
        compose.onNodeWithTag("plan-to-call").performScrollTo().assertIsOff().performClick().assertIsOn()
        look("plan-people")
        compose.onNodeWithTag("plan-editor-save").performClick()
        assertEquals("+919876543210;+919123456789", saved.single().preauthorizedCallNumber)
    }

    @Test fun somebodyNewIsOnlyCalledAfterAYesOfTheirOwn() {
        show(draft().copy(people = listOf(nora), preauthorizedCallNumber = "+919876543210"))
        compose.onAllNodesWithTag("plan-to-input").assertCountEquals(0)
        for (answer in listOf("confirm-no", "plan-call-also-yes")) {
            compose.onNodeWithTag("plan-to-more").performScrollTo().performClick()
            compose.onNodeWithTag("plan-to-input").performTextInput(if (answer == "confirm-no") "+91 97777 77777" else "+91 91111 11111")
            compose.onNodeWithTag("plan-to-found-0").performScrollTo().performClick()
            compose.onNodeWithTag(answer).performClick()
        }
        compose.onNodeWithTag("plan-editor-save").performClick()
        assertEquals("+919876543210;+919111111111", saved.single().preauthorizedCallNumber)
        assertEquals(3, saved.single().people.size)
    }

    @Test fun draggingAlongTheDayMovesTheTimeByQuarters() {
        show(draft())
        compose.onNodeWithTag("plan-day-line").performTouchInput { swipe(Offset(width * 0.4f, centerY), Offset(width * 0.75f, centerY), 300) }
        compose.onNodeWithTag("plan-editor-save").performClick()
        val at = Instant.ofEpochMilli(saved.single().nextAtMs).atZone(ZoneId.systemDefault()).toLocalTime()
        assertEquals(LocalTime.of(18, 0), at)
    }

    @Test fun whoeverIsTakenOffIsNotCalledEither() {
        show(draft().copy(people = listOf(nora), preauthorizedCallNumber = "+919876543210"))
        compose.onNodeWithTag("plan-to-call").performScrollTo().assertIsOn()
        compose.onNodeWithTag("plan-to-remove-0").performScrollTo().performClick()
        compose.onAllNodesWithTag("plan-to-call").assertCountEquals(0)
        compose.onNodeWithTag("plan-editor-save").performClick()
        assertEquals(null, saved.single().preauthorizedCallNumber)
    }

    @Test fun aNumberAllowedBeforeStaysAndCanBeTakenBack() {
        show(draft().copy(preauthorizedCallNumber = "+12025550123"))
        compose.onNodeWithTag("plan-editor-save").performClick()
        assertEquals("+12025550123", saved.single().preauthorizedCallNumber)
        compose.onNodeWithTag("plan-to-call").performScrollTo().assertIsOn().performClick()
        compose.onNodeWithTag("plan-editor-save").performClick()
        assertEquals(null, saved.last().preauthorizedCallNumber)
    }
}
