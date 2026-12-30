package com.shlok.ezer.core.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhonePauseTest {
    private val now = 1_000_000_000L

    @Test
    fun aTimedPauseEndsByItself() {
        val until = now + PhonePause.HOUR_MS
        assertEquals(PhonePause(until), PhonePause.of(true, until, now))
        assertEquals(1L, PhonePause.of(true, until, until - 1)?.left(until - 1))
        assertNull(PhonePause.of(true, until, until))
    }

    @Test
    fun withoutAnEndItStaysUntilTheUserEndsIt() {
        val pause = PhonePause.of(true, 0L, now)
        assertEquals(PhonePause(null), pause)
        assertNull(pause?.left(now))
        assertNull(PhonePause.of(false, 0L, now))
    }

    @Test
    fun aClockThatWasSetBackDoesNotMakeItLonger() =
        assertNull(PhonePause.of(true, now + PhonePause.HOUR_MS, now - 1))
}
