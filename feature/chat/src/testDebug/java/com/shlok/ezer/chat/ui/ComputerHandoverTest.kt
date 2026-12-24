package com.shlok.ezer.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.checkForEveryone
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
class ComputerHandoverTest {
    @get:Rule val compose = createComposeRule()

    @Test fun theChatSaysWhoHasItAndCanBeTakenBack() {
        var back = 0
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                Box(Modifier.testTag("page").width(360.dp).background(EzerTheme.colors.bg)) {
                    Column(Modifier.padding(vertical = 16.dp)) {
                        Box(Modifier.padding(horizontal = 12.dp)) { ComputerBanner("Claude") { back++ } }
                        ToComputerContent()
                    }
                }
            }
        }
        compose.onNodeWithTag("page").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "to-computer.png"))
        compose.onNodeWithTag("computer-back").performClick()
        assertEquals(1, back)
    }

    @Test fun everyoneCanReadIt() = compose.checkForEveryone(
        mapOf("banner" to { ComputerBanner("Claude") {} }, "sheet" to { ToComputerContent() }), "Claude",
    )
}
