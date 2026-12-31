package com.shlok.ezer.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.core.run.PhonePause
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.assertForEveryone
import com.shlok.ezer.ui.theme.EzerTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class PhonePauseCardTest {
    @get:Rule val compose = createComposeRule()

    private var pause by mutableStateOf<PhonePause?>(null)

    private fun show(look: GalleryLook = GalleryLook()) = compose.setContent {
        GalleryFrame(look) {
            Column(Modifier.fillMaxWidth().background(EzerTheme.colors.bg).padding(16.dp)) { PhonePauseCard(pause) { pause = it } }
        }
    }

    private fun picture(name: String) = compose.onRoot().captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))

    @Test fun eachPauseIsOneTapAndEndsWithOne() {
        show()
        picture("phone-pause-on")
        compose.assertForEveryone()
        compose.onNodeWithTag("phone-pause-hour").performClick()
        val left = pause!!.left(System.currentTimeMillis())!!
        assertEquals(PhonePause.HOUR_MS.toDouble(), left.toDouble(), 30_000.0)
        compose.waitForIdle()
        compose.assertForEveryone()
        compose.onNodeWithTag("phone-pause-end").performClick()
        assertNull(pause)
        compose.onNodeWithTag("phone-pause-open").performClick()
        assertEquals(PhonePause(null), pause)
        compose.waitForIdle()
        picture("phone-pause-open")
    }

    @Test fun largeTextAndDarkStillFit() {
        show(GalleryLook(dark = true, largeText = true))
        picture("phone-pause-large")
        compose.assertForEveryone()
    }
}
