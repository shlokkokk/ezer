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

    private val rate = 16_000
    private fun say(pitch: Double, last: Double = 1.0, seed: Int = 1): ShortArray {
        val random = kotlin.random.Random(seed)
        val out = ArrayList<Short>()
        fun part(ms: Int, sound: (Double) -> Double) = repeat(rate * ms / 1_000) { out += (sound(it / rate.toDouble()) * 6_000 + random.nextInt(-20, 21)).toInt().toShort() }
        part(600) { 0.0 }
        for ((low, high) in listOf(700 to 1_200, 300 to 2_300, 500 to 900, 350 to 1_900)) part(160) { t ->
            val tone = if (low == 350) high * last else high.toDouble()
            (1..25).sumOf { h -> val f = pitch * h; sin(2 * Math.PI * f * t) / h * (1.0 / (1 + Math.pow((f - low) / 120, 2.0)) + 0.7 / (1 + Math.pow((f - tone) / 160, 2.0))) }
        }
        part(700) { 0.0 }
        return out.toShortArray()
    }
    private fun chunks(sound: ShortArray) = sound.toList().chunked(WakeEar.CHUNK).map { it.toShortArray() }
    private class Look(val yes: Boolean) : WakeEar.SecondLook {
        var looks = 0
        var closed = 0
        override fun finds(sound: List<ShortArray>): Boolean { looks++; return yes }
        override fun close() { closed++ }
    }

    /** The same voice with a last sound that is a bit off is near, and a hum is not. */
    @Test fun whatOnlyNearlyFitsIsLookedAtOnceMore() {
        val lesson = com.shlok.ezer.core.voice.VoiceLesson()
        repeat(3) { lesson.add(say(118.0 + it, seed = it)) }
        val print = checkNotNull(lesson.print)
        fun near(sound: ShortArray) = com.shlok.ezer.core.voice.VoiceMatcher(print).let { m -> chunks(sound).forEach { m.hears(it) }; m.takeClosest() - print.limit }
        // Higher and higher.
        val nearly = (230..330 step 10).map { say(it.toDouble(), 0.4) }.first { near(it) in 0.01f..0.13f }

        fun hears(sound: ShortArray, look: Look, careful: Boolean = false): Boolean = WakeEar.ByVoice(print, { careful }, { look }).use { ear -> chunks(sound).any { ear.pass(listOf(it)) } }
        val yes = Look(true)
        assertEquals(true, hears(nearly, yes))
        assertEquals("closed with the ear", 1, yes.closed)
        val no = Look(false)
        assertEquals(false, hears(nearly, no))
        assertEquals("not at every chunk", true, no.looks in 1..2)
        val locked = Look(true)
        assertEquals("the lock screen wants the voice", false, hears(nearly, locked, careful = true))
        assertEquals(0, locked.looks + locked.closed)
        val silent = Look(true)
        assertEquals(false, hears(ShortArray(rate * 2) { (it % 9 - 4).toShort() }, silent))
        assertEquals("never loaded for nothing", 0, silent.looks + silent.closed)
        assertEquals("a phone without it", false, WakeEar.ByVoice(print, { false }, { null }).use { ear -> chunks(nearly).any { ear.pass(listOf(it)) } })
    }
}
