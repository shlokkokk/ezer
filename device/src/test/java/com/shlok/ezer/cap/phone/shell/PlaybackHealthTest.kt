package com.shlok.ezer.cap.phone.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackHealthTest {
    @Test
    fun headStallNeedsFrozenHeadAndLiveAudio() {
        val d = ShellCallAudio.PlaybackDiagnostics()
        assertFalse(d.headStalled(10_000))

        d.recordWrite(480, 1_000)
        d.recordPlaybackHead(0, 1_000)
        assertFalse(d.headStalled(1_500))
        assertTrue(d.headStalled(2_100))

        d.recordPlaybackHead(240, 2_200)
        assertFalse(d.headStalled(2_600))
    }

    @Test
    fun headStallCoversSilentDeathWithUnplayedAudio() {
        val d = ShellCallAudio.PlaybackDiagnostics()
        d.recordWrite(480, 1_000)
        d.recordPlaybackHead(240, 1_100)
        d.recordWrite(960, 1_200)
        assertTrue(d.headStalled(9_000))
    }

    @Test
    fun headStallClearsWhenTrackDrainsEverything() {
        val d = ShellCallAudio.PlaybackDiagnostics()
        d.recordWrite(480, 1_000)
        d.recordPlaybackHead(240, 1_100)
        assertFalse(d.headStalled(9_000))
    }

    @Test
    fun headStallResetsAcrossFlushEpochs() {
        val d = ShellCallAudio.PlaybackDiagnostics()
        d.recordWrite(480, 1_000)
        d.recordPlaybackHead(0, 1_000)
        assertTrue(d.headStalled(2_100))
        d.recordTrackFlush()
        assertFalse(d.headStalled(3_000))
    }

    @Test
    fun trackQueueAccountsWrittenPrimeAndHead() {
        val d = ShellCallAudio.PlaybackDiagnostics()
        d.recordWrite(960, 100)
        d.recordPrime(480)
        assertEquals(-1L, d.trackQueuedFrames())
        d.recordPlaybackHead(240, 200)
        assertEquals(480 + 240 - 240L, d.trackQueuedFrames())
    }

    @Test
    fun rebuildPolicyThrottlesAndEventuallyGivesUp() {
        val p = ShellCallAudio.PlaybackRebuildPolicy(maxInWindow = 3, windowMs = 15_000, minIntervalMs = 1_000)
        assertFalse(p.throttled(0))
        assertTrue(p.allow(0))
        assertTrue(p.throttled(500))
        assertFalse(p.throttled(1_000))
        assertTrue(p.allow(1_000))
        assertTrue(p.allow(2_000))
        assertFalse(p.allow(3_000))
        assertTrue(p.allow(16_500))
    }
}
