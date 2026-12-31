package com.shlok.ezer.task.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.platform.AppInfo
import com.shlok.ezer.record.DetailedTraces
import com.shlok.ezer.record.RunRecordStore
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.assertForEveryone
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class TracesApp : android.app.Application(), DetailedTraces.Owner {
    override val detailedTraces by lazy { DetailedTraces(this, AppInfo("1", 1, "", beta = false, debug = false, detailedTraces = false, adbLogs = false)) }
}

/** How a finished task is looked back at: its steps, and the pictures of the screens it saw. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TracesApp::class, sdk = [35], qualifiers = "en-rUS-w360dp-h760dp-notnight-xhdpi")
class RunPagesLookTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var store: RunRecordStore
    private lateinit var run: String

    @Before fun aFinishedTask() {
        val at = 1_760_000_000_000L
        store = RunRecordStore(File(ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "runs"), { null }, 30, { at }) { it }
        val h = store.open("Say hello to contact A")
        fun step(n: Int, said: String, tool: String?, args: String?, result: String?, changed: Boolean?) {
            h.event(RunEvent.ModelReply(at + n * 5_000L, n, said, tool, args, 500, 10, 0, 2_900, repliedAtMs = at + n * 5_000L))
            if (tool != null) h.event(RunEvent.ToolResult(at + n * 5_000L + 900, n, tool, result!!, changed, null, 900))
        }
        step(1, "I open the app.", "phone_launch_app", """{"package":"com.example.chat"}""", """{"ok":true}""", null)
        step(2, "I open the chat.", "phone_tap", "{}", """{"ok":false,"error":"invalid_arguments"}""", null)
        step(3, "The chat is open. I type the message.", "phone_type_text", """{"text":"hello"}""", """{"ok":true}""", true)
        h.media(7, picture())
        h.event(RunEvent.Media(at + 15_500, 7, 3, null))
        step(4, "Hello was sent to contact A.", null, null, null, null)
        h.event(RunEvent.TaskEnded(at + 21_000, "succeeded", "Hello was sent to contact A."))
        h.close()
        run = h.runId
    }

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

    private fun show(look: GalleryLook) = compose.setContent {
        GalleryFrame(look) { RunTimelineScreen(RunTimelineViewModel(store, run), {}, {}, {}, {}) }
    }

    private fun file(name: String) = File(System.getProperty("ezer.uiSnapshotDir"), "$name.png")

    private fun loaded() = compose.waitUntil(20_000) { compose.onAllNodesWithText("4 steps").fetchSemanticsNodes().isNotEmpty() }

    private fun looks(name: String, look: GalleryLook) {
        show(look); loaded()
        compose.onNodeWithText("Wrote a reply").performScrollTo()
        compose.onRoot().captureRoboImage(file(name))
        compose.assertForEveryone()
    }

    @Test fun light() = looks("run-steps-light", GalleryLook())
    @Test fun darkRightToLeft() = looks("run-steps-dark-rtl", GalleryLook(dark = true, rightToLeft = true))
    @Test fun largeText() = looks("run-steps-large-text", GalleryLook(largeText = true))

    private fun openStepThree() {
        loaded()
        compose.onNodeWithText("Type text", substring = true).performScrollTo().performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("screenshot").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aStepUnfoldsAndItsPictureOpens() {
        show(GalleryLook(dark = true))
        openStepThree()
        compose.waitForIdle()
        compose.onNodeWithTag("screenshot").performScrollTo().assertIsDisplayed()
        compose.onRoot().captureRoboImage(file("run-step-open"))
        compose.onNodeWithTag("screenshot").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("screenshot-close").assertIsDisplayed()
        captureScreenRoboImage(file("run-picture-whole"))
        compose.onNodeWithTag("screenshot-close").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithTag("screenshot-whole").assertCountEquals(0)
        compose.onNodeWithTag("screenshot").assertIsDisplayed()
    }

    @Test fun withoutMotionItOpensAndClosesTheSame() {
        show(GalleryLook(reduceMotion = true))
        openStepThree()
        compose.onNodeWithTag("screenshot").performScrollTo().performClick()
        compose.onNodeWithTag("screenshot-close").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithTag("screenshot-whole").assertCountEquals(0)
    }

    /** The picture on its way from the page to the whole screen. */
    @Test fun thePictureGrowsFromItsPlace() {
        show(GalleryLook(dark = true))
        openStepThree()
        compose.waitForIdle()
        compose.onNodeWithTag("screenshot").performScrollTo()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("screenshot").performClick()
        for (i in 0..5) {
            compose.mainClock.advanceTimeBy(64)
            captureScreenRoboImage(file("run-picture-grows-$i"))
        }
    }
}
