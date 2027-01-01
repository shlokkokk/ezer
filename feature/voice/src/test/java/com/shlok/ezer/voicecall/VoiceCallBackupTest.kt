package com.shlok.ezer.voicecall

import android.media.MediaRecorder
import com.shlok.ezer.voice.CallRealtimeSession
import com.shlok.ezer.voice.LiveVoiceEvent
import com.shlok.ezer.voice.LiveVoiceException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.voicecall.VoiceCallSessionTest.FakeRealtime
import com.shlok.ezer.voicecall.VoiceCallSessionTest.Harness
import kotlinx.coroutines.test.TestScope

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class VoiceCallBackupTest {
    /** A call with a main model and backups; each opens what [open] returns for its name. */
    private fun TestScope.withBackups(vararg names: String, open: suspend (String) -> CallRealtimeSession): Harness {
        val line = VoiceCallLine(names.map { VoiceCallModel(it) { open(it) } })
        return Harness(backgroundScope, connect = { line.open() }, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, line = line)
    }

    @Test fun `a model that will not connect hands the call to its backup`() = runTest {
        lateinit var h: Harness
        val opened = mutableListOf<String>()
        h = withBackups("one", "two") { opened += it; if (it == "one") throw LiveVoiceException(LiveVoiceException.Kind.AUTH) else h.rt }
        runCurrent()
        assertEquals(VoiceCallSwitch("one", "two"), h.session.switching.value)
        reachActive(h, this)
        assertEquals(null, h.session.switching.value)
        assertEquals(listOf("one", "two"), opened)
    }

    @Test fun `a model lost in the middle is replaced without a second greeting and with the old one closed`() = runTest {
        lateinit var h: Harness
        val second = FakeRealtime()
        h = withBackups("one", "two") { if (it == "one") h.rt else second }
        runCurrent()
        reachActive(h, this)
        h.rt.emit(LiveVoiceEvent.Closed)
        runCurrent()
        assertTrue(h.rt.closed)
        reachActive(h, this)
        assertEquals(1, h.rt.greetings.size)
        assertEquals(0, second.greetings.size)
    }

    @Test fun `the call fails when every model failed, and retry starts at the best one`() = runTest {
        val opened = mutableListOf<String>()
        val h = withBackups("one", "two", "three") { opened += it; throw LiveVoiceException(LiveVoiceException.Kind.NETWORK) }
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.Disconnected, 3), h.session.state.value)
        assertEquals(null, h.session.switching.value)
        h.session.retry()
        runCurrent()
        assertEquals(listOf("one", "two", "three", "one", "two", "three"), opened)
    }

    @Test fun `cancel stops at the first error and hanging up ends the call`() = runTest {
        for (hangUp in listOf(false, true)) {
            val h = withBackups("one", "two") {
                if (it == "one") throw LiveVoiceException(LiveVoiceException.Kind.RATE_LIMITED) else kotlinx.coroutines.awaitCancellation()
            }
            runCurrent()
            if (hangUp) h.session.hangup() else h.session.stopSwitching()
            runCurrent()
            assertEquals(if (hangUp) VoiceCallState.Ended(EndReason.Hangup) else VoiceCallState.Failed(VoiceCallError.RateLimited, 2), h.session.state.value)
            assertEquals(null, h.session.switching.value)
            h.session.stopSwitching()
        }
    }

    @Test fun `a limit reached in the middle goes on with the next key of the same model`() = runTest {
        lateinit var h: Harness
        val opened = mutableListOf<String>()
        val later = ArrayDeque(listOf(FakeRealtime(), FakeRealtime()))
        var keys = 1
        val line = VoiceCallLine(listOf(
            VoiceCallModel("one", hasFreeKey = { keys-- > 0 }) { opened += "one"; if (opened.size == 1) h.rt else later.removeFirst() },
            VoiceCallModel("two") { opened += "two"; later.removeFirst() },
        ))
        h = Harness(backgroundScope, connect = { line.open() }, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, line = line)
        val second = later.first()
        runCurrent()
        reachActive(h, this)
        advanceTimeBy(1_000)
        h.rt.emit(LiveVoiceEvent.Failed(LiveVoiceException(LiveVoiceException.Kind.RATE_LIMITED)))
        runCurrent()
        assertEquals("the same model is no news for the user", null, h.session.switching.value)
        reachActive(h, this)
        advanceTimeBy(1_000)
        second.emit(LiveVoiceEvent.Failed(LiveVoiceException(LiveVoiceException.Kind.RATE_LIMITED)))
        runCurrent()
        reachActive(h, this)
        assertEquals(listOf("one", "one", "two"), opened)
    }

    @Test fun `a connection that held for a while is opened again before a backup takes over`() {
        val line = VoiceCallLine(listOf("one", "two").map { VoiceCallModel(it) { error("not opened") } })
        assertEquals(VoiceCallSwitch("one", "one"), line.moveOn(VoiceCallError.Disconnected, 20_000))
        assertEquals(VoiceCallSwitch("one", "two"), line.moveOn(VoiceCallError.Disconnected, 0))
        assertEquals("a model that drops every time is given up", 5, generateSequence { line.moveOn(VoiceCallError.Disconnected, 20_000) }.take(50).count() + 1)
        line.restart()
        assertEquals(VoiceCallSwitch("one", "two"), line.moveOn(VoiceCallError.RateLimited, 20_000))
    }

    @Test fun `a phone problem does not use up the backups`() = runTest {
        val opened = mutableListOf<String>()
        lateinit var h: Harness
        h = withBackups("one", "two") { opened += it; h.rt }
        h.audio.failingSources += MediaRecorder.AudioSource.VOICE_COMMUNICATION
        h.audio.failingSources += MediaRecorder.AudioSource.MIC
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.MicSilent, 1), h.session.state.value)
        assertEquals(listOf("one"), opened)
    }

    private fun reachActive(h: Harness, scope: TestScope) {
        h.audio.offerChunk()
        scope.runCurrent()
        assertTrue("expected Active but was ${h.session.state.value}", h.session.state.value is VoiceCallState.Active)
    }
}
