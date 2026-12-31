package com.shlok.ezer.task.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class PlanPeopleTest {
    @get:Rule val compose = createComposeRule()

    private val nora = Person("Nora", listOf("+91 98765 43210", "022 1234567"), "1")
    private val dash = Person("Nora -", listOf("+91 91234 56789"), "2")
    private var draft by mutableStateOf(PlanDraft("text nora good night", firstAt = "2026-12-24 23:00", zone = "UTC"))
    private var allowed = 0

    private fun show(asksFirst: Boolean = false, contacts: List<Person> = listOf(nora, dash), mayRead: Boolean = true, callsOn: Boolean = true, callSteps: Int = 0) = compose.setContent {
        GalleryFrame(GalleryLook()) {
            Column(Modifier.testTag("page").width(360.dp).background(EzerTheme.colors.bg).padding(horizontal = EzerTheme.rowInset)) {
                PlanPeople(draft, asksFirst, contacts, { draft = it }, onAllow = { allowed++; Unit }.takeIf { !mayRead }, callsOn = callsOn, callSteps = callSteps)
            }
        }
    }

    private fun looks(name: String) = compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))

    @Test fun theClosestContactsAppearAndOneIsPicked() {
        show()
        compose.onNodeWithTag("plan-to-input").performTextInput("nora")
        compose.onAllNodesWithTag("plan-to-found-2").assertCountEquals(1)
        looks("plan-to-search")
        compose.onNodeWithTag("plan-to-found-2").performClick()
        assertEquals("Each number is its own line", listOf(dash), draft.people)
        compose.onAllNodesWithTag("plan-to-found-0").assertCountEquals(0)
        compose.onNodeWithTag("plan-to-remove-0").performClick()
        assertEquals(emptyList<Person>(), draft.people)
    }

    @Test fun anOpenNameIsSettledWithOneTap() {
        draft = draft.copy(openPeople = listOf("nora", "leo"))
        show()
        looks("plan-to-open")
        compose.onNodeWithTag("plan-to-open-0").performClick()
        compose.onNodeWithTag("plan-to-found-0").performClick()
        assertEquals(listOf("leo"), draft.openPeople)
        assertEquals(listOf(nora.copy(numbers = nora.numbers.take(1))), draft.people)
    }

    @Test fun aNumberWorksWithoutContacts() {
        show(contacts = emptyList(), mayRead = false)
        compose.onNodeWithTag("plan-to-input").performTextInput("+91 97777 77777")
        compose.onNodeWithTag("plan-to-found-0").performClick()
        assertEquals(listOf(Person("+91 97777 77777", listOf("+91 97777 77777"))), draft.people)
        compose.onNodeWithTag("plan-to-more").performClick()
        compose.onNodeWithTag("plan-to-allow").performClick()
        assertEquals(1, allowed)
    }

    @Test fun sendingWithoutAskingIsOfferedOnlyInAskFirstAndGoesWithTheLastPerson() {
        draft = draft.copy(people = listOf(dash))
        show(asksFirst = true)
        compose.onNodeWithTag("plan-to-always").performClick()
        assertEquals(true, draft.sendsAllowed)
        looks("plan-to-always")
        compose.onNodeWithTag("plan-to-remove-0").performClick()
        assertEquals(false, draft.sendsAllowed)
        compose.onAllNodesWithTag("plan-to-always").assertCountEquals(0)
    }

    @Test fun aPlanThatCallsSaysWhenCallsAreOff() {
        draft = draft.copy(people = listOf(dash))
        show(callsOn = false)
        compose.onAllNodesWithTag("plan-to-calls-off").assertCountEquals(0)
        draft = draft.copy(content = "call nora and say hello")
        compose.onAllNodesWithTag("plan-to-calls-off").assertCountEquals(1)
        looks("plan-to-calls-off")
        draft = draft.copy(content = "text nora", preauthorizedCallNumber = "+919123456789")
        compose.onAllNodesWithTag("plan-to-calls-off").assertCountEquals(1)
    }

    @Test fun aPlanThatCallsSaysWhatIsLeftToSetUp() {
        draft = draft.copy(people = listOf(dash), content = "call nora and say hello")
        show(callSteps = 2)
        compose.onNodeWithTag("plan-to-calls-off").assertTextContains("Steps left: 2", substring = true)
        looks("plan-to-calls-steps")
        draft = draft.copy(content = "text nora")
        compose.onAllNodesWithTag("plan-to-calls-off").assertCountEquals(0)
    }

    @Test fun somebodyNewIsAskedAboutRightAwayWhenThePlanSendsWithoutAsking() {
        draft = draft.copy(people = listOf(dash), sendsAllowed = true)
        show(asksFirst = true)
        compose.onNodeWithTag("plan-to-more").performClick()
        compose.onNodeWithTag("plan-to-input").performTextInput("98765")
        compose.onNodeWithTag("plan-to-found-0").performClick()
        assertEquals("No yes yet, so nothing is allowed", false, draft.sendsAllowed)
        assertEquals(2, draft.people.size)
        compose.onNodeWithTag("confirm-no").performClick()
        assertEquals(false, draft.sendsAllowed)
        compose.onAllNodesWithTag("confirm-dialog").assertCountEquals(0)
    }

    @Test fun aYesForSomebodyNewKeepsThePlanSending() {
        draft = draft.copy(people = listOf(dash), sendsAllowed = true)
        show(asksFirst = true)
        compose.onNodeWithTag("plan-to-more").performClick()
        compose.onNodeWithTag("plan-to-input").performTextInput("+91 97777 77777")
        compose.onNodeWithTag("plan-to-found-0").performClick()
        compose.onNodeWithTag("plan-to-also-yes").performClick()
        assertEquals(true, draft.sendsAllowed)
        assertEquals(2, draft.people.size)
    }

    @Test fun nothingIsAskedInTheUsualMode() {
        draft = draft.copy(people = listOf(dash))
        show()
        compose.onNodeWithTag("plan-to-more").performClick()
        compose.onNodeWithTag("plan-to-input").performTextInput("+91 97777 77777")
        compose.onNodeWithTag("plan-to-found-0").performClick()
        compose.onAllNodesWithTag("confirm-dialog").assertCountEquals(0)
    }

    @Test fun nobodyFoundSaysWhatToDo() {
        show()
        compose.onNodeWithTag("plan-to-input").performTextInput("zoe")
        compose.onNodeWithTag("plan-to-nobody").assertExists()
    }
}
