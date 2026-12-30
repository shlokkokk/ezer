package com.shlok.ezer.voice.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.test.core.app.ApplicationProvider
import com.shlok.ezer.download.DownloadPhase
import com.shlok.ezer.download.DownloadProgress
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.voice.ondevice.VoicePackCatalog
import com.shlok.ezer.voice.ondevice.VoicePackEntry
import com.shlok.ezer.voice.ondevice.VoicePackInstaller
import com.shlok.ezer.voice.ondevice.VoicePackStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class VoicePacksLookTest {
    @get:Rule val compose = createComposeRule()

    private class Ops(override val packs: List<VoicePackEntry>, val here: Set<String> = emptySet(), val loading: String? = null, val broken: String? = null) : VoicePackOps {
        val asked = mutableListOf<String>()
        override fun runnable(entry: VoicePackEntry) = true
        override fun status(entry: VoicePackEntry) = if (entry.id in here) VoicePackStatus.Installed else VoicePackStatus.NotInstalled
        override fun preflight(entry: VoicePackEntry) = VoicePackInstaller.Preflight.Ready
        override fun download(entry: VoicePackEntry) = true.also { asked += entry.id }
        override fun progress(entry: VoicePackEntry) = MutableStateFlow(when (entry.id) {
            loading -> DownloadProgress(DownloadPhase.Downloading, entry.totalBytes * 2 / 5, entry.totalBytes)
            broken -> DownloadProgress(DownloadPhase.Failed, 0, entry.totalBytes)
            else -> DownloadProgress(DownloadPhase.Idle, 0, -1)
        })
        override fun cancel(entry: VoicePackEntry) = Unit
        override suspend fun delete(entry: VoicePackEntry) = Unit
    }

    private val packs = VoicePackCatalog.load(ApplicationProvider.getApplicationContext()) { _, _ -> true }.packs

    private fun show(ops: Ops, look: GalleryLook = GalleryLook()) = compose.setContent {
        GalleryFrame(look) {
            val scope = rememberCoroutineScope()
            val model = remember { VoicePacksViewModel(ops, packs.first { "en" in it.recommendedFor }, scope, Dispatchers.Unconfined) }
            Page("Offline listening", onBack = {}) { VoicePacksSection(model) }
        }
    }

    private fun look(name: String) { compose.waitForIdle(); compose.onRoot().captureRoboImage(File("build/looks/$name.png")) }

    @Test fun nothingYet() {
        val ops = Ops(packs)
        show(ops)
        look("packs-1")
        compose.assertForEveryone()
        compose.onNodeWithTag("voice-pack-languages-whisper-base-int8").performScrollTo().performClick()
        compose.onNodeWithText("Hindi", substring = true).assertExists()
        compose.onNodeWithTag("voice-pack-download-sensevoice-small-int8").performScrollTo().performClick()
        assertEquals(listOf("sensevoice-small-int8"), ops.asked)
    }

    @Test fun oneHereOneLoadingOneFailed() {
        show(Ops(packs, setOf("dolphin-base-ctc-int8"), "sensevoice-small-int8", "whisper-base-int8"), GalleryLook(dark = true))
        look("packs-2")
        compose.assertForEveryone()
    }

    @Test fun large() { show(Ops(packs, loading = "sensevoice-small-int8"), GalleryLook(largeText = true)); look("packs-3"); compose.assertForEveryone() }

    @Test fun rightToLeft() { show(Ops(packs, loading = "sensevoice-small-int8"), GalleryLook(dark = true, rightToLeft = true)); look("packs-4"); compose.assertForEveryone() }
}
