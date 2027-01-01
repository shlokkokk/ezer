package com.shlok.ezer.voice

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HoldToTalkTest {
    
    private class FakeSession(override val live: Boolean = true, override val unlimited: Boolean = false) : SpeechSession {
        override val events: Flow<SpeechEvent> = emptyFlow()
        var released = 0
        var cancelled = 0
        override fun release() { released++ }
        override fun cancel() { cancelled++ }
    }

    private var now = 0L
    private val hold = HoldToTalk(clock = { now })

    private fun pressed(live: Boolean = true): FakeSession = FakeSession(live).also { hold.press(it) }

    @Test
    fun partialShowsLive() {
        pressed()
        hold.onEvent(SpeechEvent.Partial("book", "tickets"))
        val s = hold.state.value as HoldToTalk.State.Listening
        assertEquals("book", s.stable)
        assertEquals("tickets", s.tail)
        assertTrue(s.live)
    }

    @Test
    fun releaseGivesDone() {
        val session = pressed()
        now = 2_000
        hold.release()
        assertEquals(1, session.released)
        hold.onEvent(SpeechEvent.Final("book tickets"))
        assertEquals(HoldToTalk.State.Done("book tickets"), hold.state.value)
    }

    @Test
    fun aLoneDotIsNotSent() {
        pressed()
        now = 2_000
        hold.release()
        hold.onEvent(SpeechEvent.Final("."))
        assertEquals(HoldToTalk.State.Problem(null), hold.state.value)
    }

    @Test
    fun cancelArmedDropsText() {
        val session = pressed()
        now = 2_000
        hold.onEvent(SpeechEvent.Partial("book", "tickets"))
        hold.drag(100f, 80f)
        assertTrue((hold.state.value as HoldToTalk.State.Listening).cancelArmed)
        hold.release()
        assertEquals(HoldToTalk.State.Idle, hold.state.value)
        assertEquals(1, session.cancelled)
        assertEquals(0, session.released)
        hold.onEvent(SpeechEvent.Final("book tickets"))
        assertEquals(HoldToTalk.State.Idle, hold.state.value)
    }

    @Test
    fun dragBackDisarms() {
        pressed()
        hold.drag(100f, 80f)
        hold.drag(10f, 80f)
        assertFalse((hold.state.value as HoldToTalk.State.Listening).cancelArmed)
    }

    @Test
    fun tooShortIsNoMatch() {
        val session = pressed()
        now = 300
        hold.release()
        assertEquals(0, session.released)
        assertEquals(1, session.cancelled)
        assertEquals(HoldToTalk.State.Problem(null), hold.state.value)
        hold.onEvent(SpeechEvent.Final("book"))
        assertEquals(HoldToTalk.State.Problem(null), hold.state.value)
    }

    @Test
    fun blankFinalIsNoMatch() {
        val session = pressed()
        now = 2_000
        hold.release()
        assertEquals(1, session.released)
        assertTrue(hold.state.value is HoldToTalk.State.Listening)
        hold.onEvent(SpeechEvent.Final("  "))
        assertEquals(HoldToTalk.State.Problem(null), hold.state.value)
    }

    @Test
    fun minimumIsConfigurable() {
        val short = HoldToTalk(clock = { now }, minMs = 200)
        val session = FakeSession().also { short.press(it) }
        now = 250
        short.release()
        assertEquals(1, session.released)
        assertEquals(0, session.cancelled)
    }

    @Test
    fun maxDurationReleases() {
        val session = pressed()
        now = 30_000
        hold.tick()
        assertEquals(0, session.released)
        assertEquals(30_000L, (hold.state.value as HoldToTalk.State.Listening).elapsedMs)
        now = 60_000
        hold.tick()
        assertEquals(1, session.released)
        now = 61_000
        hold.tick()
        assertEquals(1, session.released)
    }

    @Test
    fun unlimitedSessionKeepsListeningPastTheCap() {
        val session = FakeSession(unlimited = true).also { hold.press(it) }
        assertTrue((hold.state.value as HoldToTalk.State.Listening).unlimited)
        now = 180_000
        hold.tick()
        assertEquals(0, session.released)
        assertEquals(180_000L, (hold.state.value as HoldToTalk.State.Listening).elapsedMs)
        hold.release()
        assertEquals(1, session.released)
    }

    @Test
    fun providerShowsConverting() {
        pressed(live = false)
        now = 2_000
        hold.release()
        hold.onEvent(SpeechEvent.Converting)
        assertEquals(HoldToTalk.State.Converting, hold.state.value)
        hold.onEvent(SpeechEvent.Level(0.5f))
        assertEquals(HoldToTalk.State.Converting, hold.state.value)
        hold.onEvent(SpeechEvent.Final("hello"))
        assertEquals(HoldToTalk.State.Done("hello"), hold.state.value)
    }

    @Test
    fun providerConvertsRightOnRelease() {
        val session = pressed(live = false)
        now = 2_000
        hold.release()
        assertEquals(HoldToTalk.State.Converting, hold.state.value)
        assertEquals(1, session.released)
        hold.tick()
        assertEquals(HoldToTalk.State.Converting, hold.state.value)
        hold.onEvent(SpeechEvent.Final(""))
        assertEquals(HoldToTalk.State.Problem(null), hold.state.value)
    }

    @Test
    fun failureSurfaces() {
        pressed()
        hold.onEvent(SpeechEvent.Failed(SpeechFailure.Busy))
        assertEquals(HoldToTalk.State.Problem(SpeechFailure.Busy), hold.state.value)
    }

    @Test
    fun disposeCancels() {
        val session = pressed()
        hold.dispose()
        hold.dispose()
        assertEquals(1, session.cancelled)
        assertEquals(HoldToTalk.State.Idle, hold.state.value)
    }

    @Test
    fun levelMovesWhileListening() {
        pressed()
        hold.onEvent(SpeechEvent.Level(0.7f))
        assertEquals(0.7f, (hold.state.value as HoldToTalk.State.Listening).level, 0.0001f)
    }

    @Test
    fun resetAfterDoneGoesIdle() {
        pressed()
        now = 2_000
        hold.release()
        hold.onEvent(SpeechEvent.Final("ok"))
        hold.reset()
        assertEquals(HoldToTalk.State.Idle, hold.state.value)
    }

    @Test
    fun pressAgainDropsTheOldSession() {
        val first = pressed()
        val second = pressed()
        assertEquals(1, first.cancelled)
        assertEquals(0, second.cancelled)
        assertTrue(hold.state.value is HoldToTalk.State.Listening)
    }

    @Test
    fun earlyFinalWaitsForReleaseThenAppliesOnce() {
        val session = pressed()
        now = 2_000
        hold.onEvent(SpeechEvent.Final("book tickets"))
        val s = hold.state.value as HoldToTalk.State.Listening
        assertTrue(s.ended)
        assertEquals("book tickets", s.stable)
        now = 3_000
        hold.tick()
        assertTrue(hold.state.value is HoldToTalk.State.Listening)
        hold.release()
        assertEquals(HoldToTalk.State.Done("book tickets"), hold.state.value)
        assertEquals(0, session.released)
        hold.reset()
        hold.release()
        assertEquals(HoldToTalk.State.Idle, hold.state.value)
    }

    @Test
    fun earlyFinalWithCancelArmedIsDropped() {
        val session = pressed()
        now = 2_000
        hold.drag(100f, 80f)
        hold.onEvent(SpeechEvent.Final("book tickets"))
        assertTrue(hold.state.value is HoldToTalk.State.Listening)
        hold.release()
        assertEquals(HoldToTalk.State.Idle, hold.state.value)
        assertEquals(0, session.released)
    }

    @Test
    fun earlyFinalThenDragToCancelIsDropped() {
        pressed()
        now = 2_000
        hold.onEvent(SpeechEvent.Final("book tickets"))
        hold.drag(100f, 80f)
        assertTrue((hold.state.value as HoldToTalk.State.Listening).cancelArmed)
        hold.release()
        assertEquals(HoldToTalk.State.Idle, hold.state.value)
    }

    @Test
    fun earlyFinalThenDragBackOffCancelIsApplied() {
        pressed()
        now = 2_000
        hold.drag(100f, 80f)
        hold.onEvent(SpeechEvent.Final("book tickets"))
        hold.drag(10f, 80f)
        hold.release()
        assertEquals(HoldToTalk.State.Done("book tickets"), hold.state.value)
    }

    @Test
    fun earlyFailureWithCancelArmedIsDropped() {
        pressed()
        now = 2_000
        hold.armCancel(true)
        hold.onEvent(SpeechEvent.Failed(SpeechFailure.Busy))
        assertTrue((hold.state.value as HoldToTalk.State.Listening).ended)
        hold.release()
        assertEquals(HoldToTalk.State.Idle, hold.state.value)
    }

    @Test
    fun earlyFinalAppliedWhenTimeRunsOut() {
        pressed()
        now = 2_000
        hold.onEvent(SpeechEvent.Final("ok"))
        now = 60_000
        hold.tick()
        assertEquals(HoldToTalk.State.Done("ok"), hold.state.value)
    }

    @Test
    fun pressWhileConvertingDropsTheOldSession() {
        val first = pressed(live = false)
        now = 2_000
        hold.release()
        assertEquals(HoldToTalk.State.Converting, hold.state.value)
        val second = pressed()
        assertEquals(1, first.cancelled)
        assertEquals(0, second.cancelled)
        assertTrue(hold.state.value is HoldToTalk.State.Listening)
        now = 4_000
        hold.release()
        assertEquals(1, second.released)
        hold.onEvent(SpeechEvent.Final("new"))
        assertEquals(HoldToTalk.State.Done("new"), hold.state.value)
    }

    @Test
    fun joinRules() {
        assertEquals("\u4f60\u597d", HoldToTalk.join("", "\u4f60\u597d"))
        assertEquals("\u5e2e\u6211\u8ba2\u7968", HoldToTalk.join("\u5e2e\u6211", "\u8ba2\u7968"))
        assertEquals("book a train", HoldToTalk.join("book", "a train"))
        assertEquals("\u5e2e\u6211 book", HoldToTalk.join("\u5e2e\u6211", "book"))
        assertEquals("\u597d\u7684，\u8ba2\u7968", HoldToTalk.join("\u597d\u7684，", "\u8ba2\u7968"))
        assertEquals("book ", HoldToTalk.join("book ", ""))
        assertEquals("book a", HoldToTalk.join("book ", "a"))
    }

    @Test
    fun sendArmedGivesDoneToSend() {
        val session = pressed()
        now = 2_000
        hold.aim(cancel = false, send = true)
        assertTrue((hold.state.value as HoldToTalk.State.Listening).sendArmed)
        hold.release()
        assertEquals(1, session.released)
        hold.onEvent(SpeechEvent.Final("book tickets"))
        assertEquals(HoldToTalk.State.Done("book tickets", send = true), hold.state.value)
    }

    @Test
    fun sendDisarmedFillsAsBefore() {
        pressed()
        now = 2_000
        hold.aim(cancel = false, send = true)
        hold.aim(cancel = false, send = false)
        hold.release()
        hold.onEvent(SpeechEvent.Final("book tickets"))
        assertEquals(HoldToTalk.State.Done("book tickets", send = false), hold.state.value)
    }

    @Test
    fun sendArmedKeepsPendingResultAndSendsOnRelease() {
        pressed()
        now = 2_000
        hold.onEvent(SpeechEvent.Final("book tickets"))
        hold.aim(cancel = false, send = true)
        hold.release()
        assertEquals(HoldToTalk.State.Done("book tickets", send = true), hold.state.value)
    }

    @Test
    fun sendArmedConvertsThenSends() {
        val session = pressed(live = false)
        now = 2_000
        hold.aim(cancel = false, send = true)
        hold.release()
        assertEquals(HoldToTalk.State.Converting, hold.state.value)
        assertEquals(1, session.released)
        hold.onEvent(SpeechEvent.Final("book tickets"))
        assertEquals(HoldToTalk.State.Done("book tickets", send = true), hold.state.value)
    }

    @Test
    fun sendArmedButTooShortIsNoMatch() {
        val session = pressed()
        now = 300
        hold.aim(cancel = false, send = true)
        hold.release()
        assertEquals(HoldToTalk.State.Problem(null), hold.state.value)
        assertEquals(0, session.released)
    }

    @Test
    fun cancelWinsOverSend() {
        val session = pressed()
        now = 2_000
        hold.aim(cancel = true, send = true)
        val s = hold.state.value as HoldToTalk.State.Listening
        assertTrue(s.cancelArmed)
        assertFalse(s.sendArmed)
        hold.release()
        assertEquals(HoldToTalk.State.Idle, hold.state.value)
        assertEquals(1, session.cancelled)
    }

    @Test
    fun nextPressStartsWithoutSend() {
        pressed()
        now = 2_000
        hold.aim(cancel = false, send = true)
        hold.release()
        hold.onEvent(SpeechEvent.Final("book tickets"))
        hold.reset()
        pressed()
        now = 4_000
        hold.release()
        hold.onEvent(SpeechEvent.Final("book another"))
        assertEquals(HoldToTalk.State.Done("book another", send = false), hold.state.value)
    }
}
