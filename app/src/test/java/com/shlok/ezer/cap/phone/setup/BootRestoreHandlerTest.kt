package com.shlok.ezer.cap.phone.setup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BootRestoreHandlerTest {
    @Test fun bootAndAppUpdateTakeTheSameRestorePath() {
        assertTrue(BootRestoreHandler.isRestart("android.intent.action.BOOT_COMPLETED"))
        assertTrue(BootRestoreHandler.isRestart("android.intent.action.MY_PACKAGE_REPLACED"))
        assertFalse(BootRestoreHandler.isRestart("android.intent.action.TIME_SET"))
        assertFalse(BootRestoreHandler.isRestart(null))
    }

    @Test fun manifestDeliversAppUpdateToTheBootReceiver() {
        val manifests = com.shlok.ezer.core.RepoSources().allMainManifests()
        assertTrue("No Android manifests discovered", manifests.isNotEmpty())
        val receiver = manifests.firstNotNullOf { manifest ->
            Regex("""<receiver\s+android:name="[^"]*BootRestoreReceiver".*?</receiver>""", RegexOption.DOT_MATCHES_ALL)
                .find(manifest.readText())?.value
        }
        assertTrue(receiver.contains("android.intent.action.BOOT_COMPLETED"))
        assertTrue(receiver.contains("android.intent.action.MY_PACKAGE_REPLACED"))
    }
}
