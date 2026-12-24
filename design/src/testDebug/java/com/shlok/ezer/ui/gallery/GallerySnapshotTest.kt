package com.shlok.ezer.ui.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.contracts.ThemeAccent
import com.shlok.ezer.i18n.ResourceTexts
import com.shlok.ezer.i18n.UiText
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Compares every gallery section with its stored picture. Look at a changed picture before recording it. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h4000dp-notnight-xhdpi")
class GallerySnapshotTest(private val name: String, private val section: GallerySection, private val look: GalleryLook) {
    @get:Rule val compose = createComposeRule()

    @Before fun installTexts() {
        UiText.source = ResourceTexts { RuntimeEnvironment.getApplication().resources }
    }

    @After fun removeTexts() {
        UiText.source = null
    }

    @Test fun looksTheSame() {
        // Stopped at the first frame, so spinners and other running animations are always drawn in the same position.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            GalleryFrame(look) {
                Box(Modifier.testTag("snapshot").width(360.dp).background(EzerTheme.colors.bg).padding(16.dp)) { section.Content(look.longText) }
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("snapshot").captureRoboImage(File(System.getProperty("ezer.uiSnapshotDir"), "$name.png"))
    }

    companion object {
        private val looks = mapOf(
            "light" to GalleryLook(),
            "dark" to GalleryLook(dark = true),
            "large-text" to GalleryLook(largeText = true),
            "rtl" to GalleryLook(rightToLeft = true),
            "long-text" to GalleryLook(longText = true),
        )

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> {
            val sections = GallerySection.entries.flatMap { s -> looks.map { (n, look) -> arrayOf<Any>("${s.name.lowercase()}-$n", s, look) } }
            val accents = ThemeAccent.entries.flatMap { a ->
                listOf(false, true).map { dark ->
                    arrayOf<Any>("controls-${a.name.lowercase()}-${if (dark) "dark" else "light"}", GallerySection.Controls, GalleryLook(dark = dark, accent = a))
                }
            }
            return sections + accents
        }
    }
}
