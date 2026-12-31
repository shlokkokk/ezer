package com.shlok.ezer.voice.wake

import android.content.ContextWrapper
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Test

class WakeEarTest {
    private val ear = WakeEar(ContextWrapper(null))
    private class Counts(private val at: Int) : WakeEar.Hears {
        var parts = 0
        override fun pass(parts: List<ShortArray>): Boolean { this.parts += parts.size; return this.parts >= at }
    }
    private fun read(sound: (Int) -> Int, end: Int = Int.MAX_VALUE): (ShortArray) -> Int {
        var calls = 0
        return { chunk -> if (calls++ == end) -1 else { for (i in chunk.indices) chunk[i] = sound(i).toShort(); chunk.size } }
    }

    @Test fun aMicrophoneThatGivesNothingIsNotListening() {
        val hears = Counts(1)
        assertEquals(WakeEar.End.Silenced, ear.hear(hears, { true }, read({ 0 })))
        assertEquals(0, hears.parts)
    }

    @Test fun aQuietRoomIsNotASilentMicrophone() {
        assertEquals(WakeEar.End.NoMic, ear.hear(Counts(1), { true }, read({ if (it % 40 == 0) 1 else 0 }, end = WakeEar.DEAD * 4)))
    }

    @Test fun zerosFromAMicrophoneThatIsNotMutedAreOnlyAQuietRoom() {
        assertEquals(WakeEar.End.NoMic, ear.hear(Counts(1), { false }, read({ 0 }, end = WakeEar.DEAD * 4)))
    }

    @Test fun itEndsWithThePhraseAndWithStop() {
        assertEquals(WakeEar.End.Heard, ear.hear(Counts(3), { true }, read({ (sin(it / 5.0) * 4_000).toInt() })))
        ear.stop()
        assertEquals(WakeEar.End.Stopped, ear.hear(Counts(3), { true }, read({ 1 })))
    }
}
