package com.shlok.ezer.about

import android.content.Context
import com.shlok.ezer.download.ApkRejected
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RefusedUpdatesTest {
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("refused", Context.MODE_PRIVATE)
    private var installed = 1L
    private fun refused() = RefusedUpdates(prefs) { installed }
    private val release = ReleaseInfo("1.0.0", "1.0.0", "", null, "p", "https://x/a.apk", 5L, "sha256:aa")

    @Test fun aRefusedFileIsRememberedAcrossStarts() {
        assertNull(refused().reason(release))
        refused().remember(release, ApkRejected.Reason.Signer)
        assertEquals(ApkRejected.Reason.Signer, refused().reason(release))
        assertEquals("New notes do not make it a new file", ApkRejected.Reason.Signer, refused().reason(release.copy(notes = "changed")))
    }

    @Test fun anotherFileOrAnotherInstallationGetsANewChance() {
        refused().remember(release, ApkRejected.Reason.Corrupt)
        assertNull(refused().reason(release.copy(apkUrl = "https://x/b.apk")))
        assertNull("uploaded again under the same version", refused().reason(release.copy(apkDigest = "sha256:bb")))
        installed = 2L
        assertNull(refused().reason(release))
        installed = 1L
        refused().forget()
        assertNull(refused().reason(release))
    }

    @Test fun aReasonNobodyKnowsAnyMoreDoesNotCount() {
        refused().remember(release, ApkRejected.Reason.Signer)
        prefs.edit().putString("reason", "Gone").commit()
        assertNull(refused().reason(release))
    }

    @Test fun thereHasToBeRoomForTheFileAndTheInstaller() {
        UpdateSpace.require(free = 200, size = 100)
        UpdateSpace.require(free = 0, size = 100)
        assertEquals(200L, assertThrows(NotEnoughSpace::class.java) { UpdateSpace.require(free = 199, size = 100) }.needed)
    }

    /** A build that was signed with another key would otherwise fetch the whole file on every start of the app. */
    @Test fun whatWasRefusedIsNotDownloadedByItself() {
        val app = RuntimeEnvironment.getApplication()
        val official = release.copy(apkUrl = "https://github.com/shlokkokk/ezer/releases/download/v1.0.0/Ezer-v1.0.0-arm64.apk")
        val updater = ApkUpdater(app)
        val automatic = AutomaticUpdates(app, updater)
        assertEquals(true, automatic.willFetch(official))
        val at = app.packageManager.getPackageInfo(app.packageName, 0).firstInstallTime
        RefusedUpdates(app.getSharedPreferences("apk-update-refused", Context.MODE_PRIVATE)) { at }.remember(official, ApkRejected.Reason.Signer)
        assertEquals(false, automatic.willFetch(official))
        assertEquals(ApkRejected.Reason.Signer, updater.refusal(official))
        updater.download(official)
        assertNull("asked for by hand it is tried again", updater.refusal(official))
    }
}
