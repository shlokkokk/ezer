package com.shlok.ezer.task

import com.shlok.ezer.cap.phone.shell.AppAudioKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppMuterTest {
    
    private class FakeAudio : AudioPort {
        val modes = mutableMapOf<String, String>()
        val mutes = mutableListOf<String>()
        val failing = mutableSetOf<String>()
        override fun mode(packageName: String) = if (packageName in failing) null else modes[packageName] ?: "default"
        override fun mute(packageName: String): Boolean {
            if (packageName in failing) return false
            mutes += packageName
            modes[packageName] = "ignore"
            return true
        }
        override fun setMode(packageName: String, mode: String): Boolean {
            if (packageName in failing) return false
            modes[packageName] = mode
            return true
        }
        val silenced = mutableListOf<String>()
        var canSilence = true
        override fun silence(packageName: String): Boolean {
            silenced += packageName
            return canSilence
        }
    }

    private val audio = FakeAudio()
    private val store = MemoryMarker()
    private val record = AudioMute(audio, store)
    private val onMain = mutableSetOf<String>()
    private val failed = mutableListOf<String>()
    private val muter = AppMuter(
        record,
        mutable = { it != "ezer.self" && it != "system.ui" },
        onMainScreen = { pkg, user -> AppAudioKey.of(pkg, user) in onMain },
        failed = { failed += it },
        audible = { _, _ -> heard },
    )
    
    private var heard: Set<String>? = emptySet()

    @Test fun mutesBeforeLaunchAndDoesNotMuteAgainOnceOpened() {
        muter.beforeOpen("video.app", null)
        assertEquals(listOf("video.app"), audio.mutes)
        muter.opened("video.app", null)
        assertEquals(listOf("video.app"), audio.mutes)
        assertTrue(failed.isEmpty())
    }

    @Test fun refusedLaunchRestoresTheEarlyMute() {
        audio.modes["video.app"] = "allow"
        muter.beforeOpen("video.app", null)
        muter.notOpened("video.app", null)
        assertEquals("allow", audio.modes["video.app"])
        assertNull(store.saved)
        muter.beforeOpen("music.app", null)
        muter.opened("music.app", null)
        muter.notOpened("music.app", null)
        assertEquals("ignore", audio.modes["music.app"])
    }

    @Test fun earlyMuteFailureIsReportedOnlyWhenTheAppOpens() {
        audio.failing += "video.app"
        muter.beforeOpen("video.app", null)
        assertTrue(failed.isEmpty())
        muter.opened("video.app", null)
        assertEquals(listOf("video.app"), failed)
    }

    @Test fun newPackageMidTaskIsMutedOnce() {
        muter.beforeOpen("feed.app", null)
        muter.opened("feed.app", null)
        muter.opened("player.app", null)
        muter.opened("player.app", null)
        muter.opened("feed.app", null)
        assertEquals(listOf("feed.app", "player.app"), audio.mutes)
    }

    @Test fun copyInAnotherUserIsMutedSeparately() {
        muter.beforeOpen("chat.app", 10)
        muter.opened("chat.app", 10)
        assertEquals(listOf("chat.app@10"), audio.mutes)
        assertFalse("chat.app" in audio.modes)
        muter.opened("chat.app", null)
        assertEquals(listOf("chat.app@10", "chat.app"), audio.mutes)
    }

    @Test fun restoreAllAtEndCoversEarlyAndMidTaskMutes() {
        audio.modes["feed.app"] = "allow"
        audio.modes["chat.app@10"] = "deny"
        muter.beforeOpen("feed.app", null)
        muter.opened("feed.app", null)
        muter.opened("player.app", null)
        muter.opened("chat.app", 10)
        assertTrue(record.restoreAll())
        assertEquals("allow", audio.modes["feed.app"])
        assertEquals("default", audio.modes["player.app"])
        assertEquals("deny", audio.modes["chat.app@10"])
        assertNull(store.saved)
    }

    @Test fun neverTouchesOwnOrSystemOrMainScreenApps() {
        muter.opened("ezer.self", null)
        muter.opened("system.ui", null)
        onMain += "maps.app"
        muter.beforeOpen("maps.app", null)
        assertTrue(audio.mutes.isEmpty())
        muter.opened("maps.app", null)
        assertTrue(audio.mutes.isEmpty())
        assertEquals(listOf("maps.app"), failed)
    }

    @Test fun midTaskFailureIsNoted() {
        audio.failing += "player.app"
        muter.opened("player.app", null)
        assertEquals(listOf("player.app"), failed)
    }

    @Test fun releaseForTakeoverThenMuteAgain() {
        audio.modes["video.app"] = "allow"
        muter.opened("video.app", null)
        assertTrue(muter.release("video.app", null))
        assertEquals("allow", audio.modes["video.app"])
        muter.opened("video.app", null)
        assertEquals("ignore", audio.modes["video.app"])
        assertTrue(record.restoreAll())
        assertEquals("allow", audio.modes["video.app"])
    }

    @Test fun manualUnmuteKeepsSoundUntilTaskEnd() {
        audio.modes["video.app"] = "allow"
        muter.opened("video.app", null)
        assertTrue(muter.unmute("video.app", null))
        assertEquals("allow", audio.modes["video.app"])
        muter.opened("video.app", null)
        muter.beforeOpen("video.app", null)
        assertEquals(listOf("video.app"), audio.mutes)
        assertNull(store.saved)
        assertTrue(record.restoreAll())
        assertEquals("allow", audio.modes["video.app"])
    }

    @Test fun manualMuteAgainRestoresAutomaticMutingAndTaskEndRestore() {
        audio.modes["video.app"] = "allow"
        muter.opened("video.app", null)
        assertTrue(muter.unmute("video.app", null))
        assertTrue(muter.muteAgain("video.app", null))
        assertEquals("ignore", audio.modes["video.app"])
        muter.opened("video.app", null)
        assertEquals(listOf("video.app", "video.app"), audio.mutes)
        assertTrue(record.restoreAll())
        assertEquals("allow", audio.modes["video.app"])
        assertNull(store.saved)
    }

    @Test fun manualMuteAgainMutesEvenWhenVisibleOnMainScreen() {
        audio.modes["maps.app"] = "allow"
        onMain += "maps.app"
        muter.opened("maps.app", null)
        assertTrue(failed.isNotEmpty())
        assertTrue(muter.unmute("maps.app", null))
        assertTrue(muter.muteAgain("maps.app", null))
        assertEquals("ignore", audio.modes["maps.app"])
    }

    @Test fun failedManualMuteAgainKeepsRestoreStateForRetry() {
        audio.modes["video.app"] = "allow"
        muter.opened("video.app", null)
        assertTrue(muter.unmute("video.app", null))
        audio.failing += "video.app"
        assertFalse(muter.muteAgain("video.app", null))
        assertTrue("video.app" in muter.userUnmuted.value)
        audio.failing -= "video.app"
        assertTrue(muter.muteAgain("video.app", null))
        assertTrue(muter.userUnmuted.value.isEmpty())
    }

    @Test fun userUnmutedFlowTracksManualToggles() {
        audio.modes["video.app"] = "allow"
        muter.opened("video.app", null)
        assertTrue(muter.userUnmuted.value.isEmpty())
        assertTrue(muter.unmute("video.app", null))
        assertEquals(setOf("video.app"), muter.userUnmuted.value)
        assertTrue(muter.muteAgain("video.app", null))
        assertTrue(muter.userUnmuted.value.isEmpty())
    }

    @Test fun manualUnmuteSurvivesTakeoverCycles() {
        audio.modes["video.app"] = "allow"
        muter.opened("video.app", null)
        assertTrue(muter.unmute("video.app", null))
        assertTrue(muter.release("video.app", null))
        muter.opened("video.app", null)
        assertTrue(muter.release("video.app", null))
        muter.opened("video.app", null)
        assertEquals(listOf("video.app"), audio.mutes)
        assertEquals("allow", audio.modes["video.app"])
    }

    @Test fun manualUnmuteWithoutLedgerAlsoSkipsFutureAutomaticMute() {
        assertTrue(muter.unmute("video.app", 10))
        muter.beforeOpen("video.app", 10)
        muter.opened("video.app", 10)
        assertTrue(audio.mutes.isEmpty())
        assertTrue(failed.isEmpty())
    }

    @Test fun failedManualUnmuteKeepsLedgerAndRepeatedClickRetries() {
        audio.modes["video.app"] = "allow"
        muter.beforeOpen("video.app", null)
        audio.failing += "video.app"
        assertFalse(muter.unmute("video.app", null))
        assertEquals("ignore", audio.modes["video.app"])
        assertEquals(mapOf("video.app" to "allow"), store.saved)
        audio.failing -= "video.app"
        assertTrue(muter.unmute("video.app", null))
        assertEquals("allow", audio.modes["video.app"])
        assertNull(store.saved)
    }

    @Test fun failedManualUnmuteRemainsCoveredByTaskEndRestore() {
        audio.modes["video.app"] = "allow"
        muter.opened("video.app", null)
        audio.failing += "video.app"
        assertFalse(muter.unmute("video.app", null))
        audio.failing -= "video.app"
        assertTrue(record.restoreAll())
        assertEquals("allow", audio.modes["video.app"])
        assertNull(store.saved)
    }

    @Test fun mutedAppsShownOnMainGetSoundBackAndAreMutedAgainWhenBack() {
        audio.modes["qq.app"] = "allow"
        audio.modes["video.app@10"] = "allow"
        muter.opened("qq.app", null)
        muter.opened("video.app", 10)
        onMain += "qq.app"
        onMain += "video.app@10"
        muter.releaseShownOnMain()
        assertEquals("allow", audio.modes["qq.app"])
        assertEquals("allow", audio.modes["video.app@10"])
        assertNull(store.saved)
        onMain.clear()
        muter.opened("qq.app", null)
        assertEquals("ignore", audio.modes["qq.app"])
    }

    @Test fun explicitMuteAgainStaysMutedOnMain() {
        audio.modes["qq.app"] = "allow"
        muter.opened("qq.app", null)
        assertTrue(muter.unmute("qq.app", null))
        assertTrue(muter.muteAgain("qq.app", null))
        onMain += "qq.app"
        muter.releaseShownOnMain()
        assertEquals("ignore", audio.modes["qq.app"])
    }

    @Test fun audioKeyRoundTrips() {
        assertEquals("a.app", AppAudioKey.of("a.app", null))
        assertEquals("a.app@999", AppAudioKey.of("a.app", 999))
        assertEquals("a.app" to null, AppAudioKey.parse("a.app"))
        assertEquals("a.app" to 999, AppAudioKey.parse("a.app@999"))
        assertNull(AppAudioKey.parse("a app; rm"))
    }

    @Test fun mutedButStillAudibleTriesSecondPathThenWarns() {
        muter.opened("shop.app", null)
        assertEquals(setOf("shop.app"), muter.silenced.value)
        heard = setOf("shop.app")
        muter.check(1)
        assertEquals(setOf("shop.app"), muter.silenced.value)
        assertTrue(audio.silenced.isEmpty())
        muter.check(1)
        assertEquals(listOf("shop.app"), audio.silenced)
        assertTrue(muter.silenced.value.isEmpty())
        assertTrue(failed.isEmpty())
        muter.check(1)
        muter.check(1)
        assertEquals(listOf("shop.app"), failed)
        assertTrue(muter.silenced.value.isEmpty())
        heard = emptySet()
        muter.check(1)
        assertEquals(setOf("shop.app"), muter.silenced.value)
    }

    @Test fun secondPathThatWorksIsNotReported() {
        muter.opened("shop.app", null)
        heard = setOf("shop.app")
        muter.check(1)
        muter.check(1)
        heard = emptySet()
        muter.check(1)
        assertTrue(failed.isEmpty())
        assertEquals(setOf("shop.app"), muter.silenced.value)
        heard = setOf("shop.app")
        muter.check(1)
        assertEquals(listOf("shop.app", "shop.app"), audio.silenced)
        assertTrue(failed.isEmpty())
    }

    @Test fun secondPathUnavailableWarnsRightAway() {
        audio.canSilence = false
        muter.opened("shop.app", 10)
        heard = setOf("shop.app@10")
        muter.check(1)
        muter.check(1)
        assertEquals(listOf("shop.app"), failed)
        assertFalse("shop.app@10" in muter.silenced.value)
    }

    @Test fun unknownPlaybackChangesNothing() {
        muter.opened("shop.app", null)
        heard = null
        repeat(3) { muter.check(1) }
        assertEquals(setOf("shop.app"), muter.silenced.value)
        assertTrue(audio.silenced.isEmpty())
        assertTrue(failed.isEmpty())
    }

    @Test fun audibleAppOnScreenThatWasNeverMutedGetsMuted() {
        heard = setOf("player.app")
        muter.check(1)
        assertEquals(listOf("player.app"), audio.mutes)
        heard = setOf("system.ui")
        muter.check(1)
        assertEquals(listOf("player.app"), audio.mutes)
    }

    @Test fun pipShowsSoundUnlessReallyMuted() {
        audio.failing += "a.app"
        muter.opened("a.app", null)
        muter.opened("b.app", null)
        muter.opened("c.app", null)
        assertTrue(muter.unmute("b.app", null))
        assertEquals(setOf("c.app"), muter.silenced.value)
        assertTrue(muter.release("c.app", null))
        assertTrue(muter.silenced.value.isEmpty())
        assertTrue(muter.muteAgain("c.app", null))
        assertEquals(setOf("c.app"), muter.silenced.value)
    }
}
