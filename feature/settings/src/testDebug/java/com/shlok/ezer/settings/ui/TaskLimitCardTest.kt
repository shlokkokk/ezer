package com.shlok.ezer.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.engine.model.TaskLimit
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.assertForEveryone
import com.shlok.ezer.ui.theme.EzerTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class TaskLimitCardTest {
    @get:Rule val compose = createComposeRule()

    private val picked = mutableListOf<Long?>()

    private fun show(limit: Long?, usual: TaskLimit.Usual? = TaskLimit.Usual(30, 84_000, 912_000)) = compose.setContent {
        GalleryFrame(GalleryLook()) {
            Column(Modifier.fillMaxWidth().background(EzerTheme.colors.bg)) {
                TaskLimitRow(limit) {}
                TaskLimitChoices(limit, usual) { picked += it }
            }
        }
    }

    @Test fun theChoicesAndWhatTasksUsuallyNeed() {
        show(500_000)
        compose.onNodeWithTag("task-limit-500000").assertIsSelected()
        compose.onNodeWithTag("task-limit-usual").assertTextContains("84K", substring = true)
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "task-limit.png"))
        compose.assertForEveryone()
        compose.onNodeWithTag("task-limit-1000000").performScrollTo().performClick()
        compose.onNodeWithTag("task-limit-none").performScrollTo().performClick()
        assertEquals(listOf(1_000_000L, null), picked)
    }

    @Test fun aNumberThatIsNotInTheListIsStillShown() {
        show(123_000, usual = null)
        compose.onNodeWithTag("task-limit-123000").assertIsSelected()
    }

    @Test fun theWeeksOfTasks() {
        val monday = java.time.LocalDate.of(2026, 12, 21)
        val weeks = listOf(
            com.shlok.ezer.core.run.record.TaskWeek(monday, 12, 2, 1, 4_800_000, 340_000), com.shlok.ezer.core.run.record.TaskWeek(monday.minusWeeks(1), 0, 0, 0, 0, 0),
            com.shlok.ezer.core.run.record.TaskWeek(monday.minusWeeks(2), 0, 0, 2, 40_000, 0), com.shlok.ezer.core.run.record.TaskWeek(monday.minusWeeks(3), 3, 0, 0, 600_000, 9_000),
        )
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                Column(Modifier.fillMaxWidth().background(EzerTheme.colors.bg)) { TaskLimitRow(null) {}; TaskWeeksCard(com.shlok.ezer.core.run.record.TaskWeeks(weeks, monday.minusWeeks(3), false), monday.plusDays(4)) }
            }
        }
        compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "task-weeks.png"))
        compose.assertForEveryone()
    }
}
