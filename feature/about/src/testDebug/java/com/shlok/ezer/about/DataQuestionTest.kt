package com.shlok.ezer.about

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DataQuestionTest {
    private val app = RuntimeEnvironment.getApplication()
    private var now = 1_000_000_000L
    private fun question() = DataQuestion(app.getSharedPreferences("q", Context.MODE_PRIVATE)) { now }
    private val release = ReleaseInfo("1.0.1", "1.0.1", "", null, "p",
        "https://github.com/shlokkokk/ezer/releases/download/v1.0.1/Ezer-v1.0.1-arm64.apk", 127_000_000L, null)

    @Test fun onceADayAndNeverAgainAfterANo() {
        assertTrue(question().mayAsk(release))
        question().asked(release)
        assertFalse(question().mayAsk(release))
        assertTrue("another version", question().mayAsk(release.copy(apkUrl = "https://x/2.apk")))
        now += 24 * 60 * 60 * 1000L
        assertTrue(question().mayAsk(release))
        now -= 48 * 60 * 60 * 1000L
        assertTrue("the clock was set back", question().mayAsk(release))
        question().saidNo(release)
        now += 480 * 60 * 60 * 1000L
        assertFalse(question().mayAsk(release))
        assertFalse("nothing to download", question().mayAsk(release.copy(apkUrl = null)))
    }

    private fun onMobileData() {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        val shadow = shadowOf(manager)
        @Suppress("DEPRECATION")
        shadow.setActiveNetworkInfo(org.robolectric.shadows.ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED,
            ConnectivityManager.TYPE_MOBILE, 0, true, NetworkInfo.State.CONNECTED))
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        shadow.setNetworkCapabilities(manager.activeNetwork, caps)
    }

    @Test fun onMobileDataItAsksAndDownloadsNothing() = runBlocking {
        onMobileData()
        val updater = ApkUpdater(app)
        val updates = AutomaticUpdates(app, updater)
        assertEquals(UpdateNetwork.MobileData, updates.network())
        val watch = launch { updates.watch(MutableStateFlow(UpdateState(update = release))) }
        assertEquals(release, withTimeout(10_000) { updates.onData.first { it != null } })
        assertEquals(com.shlok.ezer.download.DownloadPhase.Idle, updater.state(release).phase)
        updates.dataAnswered(release, no = true)
        assertNull(updates.onData.value)
        watch.cancel()
    }
}
