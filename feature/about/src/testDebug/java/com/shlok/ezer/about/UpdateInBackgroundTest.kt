package com.shlok.ezer.about

import android.app.Application
import android.app.DownloadManager
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.shlok.ezer.contracts.AppIntentExtras
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

/** Auto-update while nobody has Ezer open. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = UpdateInBackgroundTest.App::class)
class UpdateInBackgroundTest {
    class App : Application(), ApkUpdater.Owner {
        override val apkUpdater by lazy { ApkUpdater(this) }
    }

    private val app = RuntimeEnvironment.getApplication() as App
    private val jobs = app.getSystemService(JobScheduler::class.java)
    private val downloads = app.getSystemService(DownloadManager::class.java)
    private val notes = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val updates = AutomaticUpdates(app, app.apkUpdater)
    private val release = ReleaseInfo("9.0.0", "9.0.0", "", null, "p",
        "https://github.com/shlokkokk/ezer/releases/download/v9.0.0/Ezer-v9.0.0.apk", 120_000_000L, null)

    private fun network(vararg transports: Int, metered: Boolean) {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        transports.forEach(shadowOf(caps)::addTransportType)
        if (!metered) shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, caps)
    }

    /** A checker that knows [release] already and was online a moment ago. */
    private fun checker(): UpdateChecker {
        val file = File(app.cacheDir, "update.json")
        file.writeText("""{"lastAttempt":${System.currentTimeMillis()},"latestOfficial":true,"latest":${Releases.toJson(release)}}""")
        return UpdateChecker(file, "1.0.0")
    }

    private fun look() = runBlocking { updates.inBackground(checker()) }
    /** The stand-in for the download manager knows no states, so what was given to it counts. */
    private fun asked() = shadowOf(downloads).requestCount

    @Test fun itLooksNowAndThenOnFreeWifiAndNotWhenSwitchedOff() {
        updates.planAhead()
        val job = jobs.allPendingJobs.single()
        assertTrue(job.isPeriodic && job.isPersisted)
        @Suppress("DEPRECATION") assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, job.networkType)
        updates.setEnabled(false)
        assertEquals(emptyList<JobInfo>(), jobs.allPendingJobs)
        updates.planAhead()
        assertEquals(emptyList<JobInfo>(), jobs.allPendingJobs)
        updates.setEnabled(true)
        assertEquals(1, jobs.allPendingJobs.size)
    }

    @Test fun androidDownloadsItSoItGoesOnWhenEzerIsClosed() {
        network(NetworkCapabilities.TRANSPORT_WIFI, metered = false)
        look()
        assertEquals(1, asked())
    }

    @Test fun aVpnOverWifiIsFineAndOverMobileDataIsNot() {
        network(NetworkCapabilities.TRANSPORT_VPN, NetworkCapabilities.TRANSPORT_CELLULAR, metered = false)
        look()
        assertEquals(0, asked())
        network(NetworkCapabilities.TRANSPORT_WIFI, metered = true)
        look()
        assertEquals("a hotspot", 0, asked())
        network(NetworkCapabilities.TRANSPORT_VPN, NetworkCapabilities.TRANSPORT_WIFI, metered = false)
        look()
        assertEquals(1, asked())
    }

    @Test fun whatTheOwnerDeletedDoesNotComeBackAfterARestart() {
        network(NetworkCapabilities.TRANSPORT_WIFI, metered = false)
        updates.dismiss(release)
        assertFalse(AutomaticUpdates(app, app.apkUpdater).willFetch(release))
        look()
        assertEquals(0, asked())
        updates.wanted(release)
        look()
        assertEquals(1, asked())
    }

    @Test fun onlyTheOwnDownloadIsLookedAt() {
        network(NetworkCapabilities.TRANSPORT_WIFI, metered = false)
        look()
        val mine = app.getSharedPreferences("apk-update", Context.MODE_PRIVATE).getLong("id", -1)
        fun done(id: Long) = UpdateDownloaded().onReceive(app, Intent(DownloadManager.ACTION_DOWNLOAD_COMPLETE).putExtra(DownloadManager.EXTRA_DOWNLOAD_ID, id))
        done(mine + 1); done(-1)
        assertEquals(emptyList<JobInfo>(), jobs.allPendingJobs)
        done(mine)
        assertEquals(1, jobs.allPendingJobs.size)
    }

    @Test fun theNoteOpensThePageThatInstallsIt() {
        shadowOf(app.packageManager).apply {
            val main = android.content.ComponentName(app, "Main")
            addActivityIfNotPresent(main)
            addIntentFilterForActivity(main, android.content.IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        }
        assertTrue(UpdateNotice.show(app, release))
        val note = notes.allNotifications.single()
        assertEquals("Ezer 9.0.0 is ready", note.extras.getString("android.title"))
        assertTrue(shadowOf(note.contentIntent).savedIntent.getBooleanExtra(AppIntentExtras.EXTRA_OPEN_UPDATE, false))
        app.apkUpdater.cancel()
        assertEquals("gone with the file", 0, notes.size())
        notes.setNotificationsEnabled(false)
        assertFalse(UpdateNotice.show(app, release))
    }

    @Test fun aFileThatIsNotThereIsNotToldAsReady() = runBlocking {
        updates.tellReady(release)
        assertEquals(0, notes.size())
        assertNull(updates.ready.value)
    }
}
