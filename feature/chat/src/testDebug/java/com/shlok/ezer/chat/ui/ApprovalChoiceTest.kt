package com.shlok.ezer.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.action.ApprovalMode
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

/** How often Ezer asks, chosen for one chat. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class ApprovalChoiceTest {
    @get:Rule val compose = createComposeRule()
    private val picked = mutableListOf<ApprovalMode?>()
    private var closed = 0

    private fun sheet(ui: ApprovalUi) = compose.setContent {
        GalleryFrame(GalleryLook()) { ApprovalSheet(ui, onPick = { picked += it }, onDismiss = { closed++ }) }
    }

    private fun composer(ui: ApprovalUi, model: MainModelUi = MainModelUi()) = compose.setContent {
        GalleryFrame(GalleryLook()) {
            Box(Modifier.testTag("page").fillMaxSize().background(EzerTheme.colors.bg)) {
                Composer(Modifier.align(Alignment.BottomCenter), "", {}, ComposerMode.Idle, false, {}, {}, onPlus = {}, approval = ui, mainModel = model)
            }
        }
    }

    private fun looks(name: String) =
        compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))

    @Test fun workingOnItsOwnIsConfirmedOnceMore() {
        sheet(ApprovalUi(true))
        compose.onNodeWithTag("approval-Autonomous").performScrollTo().performClick()
        assertEquals(emptyList<ApprovalMode?>(), picked)
        compose.onNodeWithTag("approval-yes").performClick()
        assertEquals(listOf<ApprovalMode?>(ApprovalMode.Autonomous), picked)
        assertEquals(1, closed)
    }

    @Test fun askingMoreNeedsNoQuestion() {
        sheet(ApprovalUi(true, own = ApprovalMode.Autonomous))
        compose.onNodeWithTag("approval-Ask").performScrollTo().performClick()
        assertEquals(listOf<ApprovalMode?>(ApprovalMode.Ask), picked)
    }

    @Test fun balancedHasNoLabelUntilAChatChoosesIt() {
        assertEquals(listOf(false, false, true, true, true), listOf(
            ApprovalUi(), ApprovalUi(true), ApprovalUi(true, general = ApprovalMode.Ask),
            ApprovalUi(true, own = ApprovalMode.Balanced, general = ApprovalMode.Ask), ApprovalUi(true, own = ApprovalMode.Autonomous),
        ).map { it.labelled })
        composer(ApprovalUi(true))
        compose.onAllNodesWithTag("approval-chip").assertCountEquals(0)
    }

    @Test fun theLabelStandsBesideTheTextBox() {
        composer(ApprovalUi(true, own = ApprovalMode.Ask), MainModelUi(available = true, fallback = true, label = "A model with a very long name indeed"))
        compose.onNodeWithText("Ask first").assertExists()
        looks("composer-ask-first")
    }
}
