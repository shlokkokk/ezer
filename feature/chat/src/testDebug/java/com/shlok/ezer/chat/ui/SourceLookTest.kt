package com.shlok.ezer.chat.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.record.RunRecordStore
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.assertForEveryone
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h760dp-notnight-xhdpi")
class SourceLookTest {
    @get:Rule val compose = createComposeRule()

    /** A made-up chat, drawn so that top, middle and end can be told apart. */
    private fun picture(height: Int = 1560): ByteArray {
        val b = Bitmap.createBitmap(720, height, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        Canvas(b).apply {
            drawColor(0xFF12382F.toInt())
            p.color = 0xFF0C1F1A.toInt(); drawRect(0f, 0f, 720f, 130f, p)
            p.color = 0xFFE9F2EE.toInt(); p.textSize = 40f; drawText("Contact A", 120f, 80f, p)
            for (i in 0 until height / 200) {
                val mine = i % 2 == 1
                p.color = if (mine) 0xFF1F6B4F.toInt() else 0xFF22302C.toInt()
                val left = if (mine) 300f else 40f
                drawRoundRect(left, 180f + i * 190, left + 380, 310f + i * 190, 30f, 30f, p)
                p.color = 0xFFE9F2EE.toInt(); p.textSize = 32f; drawText("Message ${i + 1}", left + 30, 255f + i * 190, p)
            }
        }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun show(look: GalleryLook, height: Int = 1560) {
        val at = 1_760_000_000_000L
        val store = RunRecordStore(File(ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "runs"), { null }, 30, { at }) { it }
        val h = store.open("Say hello to contact A")
        h.media(7, picture(height))
        h.event(RunEvent.Media(at + 5_000, 7, 6, "com.example.chat"))
        h.close()
        compose.setContent { GalleryFrame(look) { SourceScreen(SourceViewModel(store, h.runId, null) { "Chat" }) {} } }
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("screenshot").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    private fun file(name: String) = File(System.getProperty("ezer.uiSnapshotDir"), "$name.png")

    /** The whole picture is on the page without scrolling. */
    @Test fun dark() {
        show(GalleryLook(dark = true))
        compose.onRoot().captureRoboImage(file("proof-dark"))
        compose.onNodeWithTag("screenshot").assertIsDisplayed()
        compose.assertForEveryone()
    }

    @Test fun largeTextRightToLeft() {
        show(GalleryLook(largeText = true, rightToLeft = true))
        compose.onRoot().captureRoboImage(file("proof-large-text-rtl"))
        compose.assertForEveryone()
    }

    @Test fun aLongPictureScrollsAndIsPulledAway() {
        show(GalleryLook(), height = 5_000)
        compose.onRoot().captureRoboImage(file("proof-long"))
        compose.onNodeWithTag("screenshot").performClick()
        compose.waitForIdle()
        captureScreenRoboImage(file("proof-long-whole"))
        compose.onNodeWithTag("screenshot-whole").performTouchInput { swipeUp() }
        compose.waitForIdle()
        captureScreenRoboImage(file("proof-long-scrolled"))
        compose.onNodeWithTag("screenshot-whole").performTouchInput { swipeDown(startY = 300f, endY = 900f) }
        compose.waitForIdle()
        compose.onNodeWithTag("screenshot-close").assertIsDisplayed()
    }

    @Test fun aCloserLookAndPullingItAway() {
        show(GalleryLook())
        compose.onNodeWithTag("screenshot").performClick()
        compose.onNodeWithTag("screenshot-whole").performTouchInput { doubleClick(Offset(200f, 400f)) }
        compose.waitForIdle()
        captureScreenRoboImage(file("proof-closer"))
        compose.onNodeWithTag("screenshot-whole").performTouchInput { doubleClick(center) }
        compose.waitForIdle()
        compose.onNodeWithTag("screenshot-whole").performTouchInput { swipeDown() }
        compose.waitForIdle()
        compose.onAllNodesWithTag("screenshot-whole").assertCountEquals(0)
    }

    @Test fun aTapPutsItAwayToo() {
        show(GalleryLook())
        compose.onNodeWithTag("screenshot").performClick()
        compose.onNodeWithTag("screenshot-whole").performTouchInput { down(center); up() }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        compose.onAllNodesWithTag("screenshot-whole").assertCountEquals(0)
    }
}
