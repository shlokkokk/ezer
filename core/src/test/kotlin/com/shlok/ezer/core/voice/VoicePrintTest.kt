package com.shlok.ezer.core.voice

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePrintTest {
    private val rate = 16_000
    private val name = listOf(700 to 1200, 300 to 2300, 500 to 900, 350 to 1900)
    private val other = listOf(300 to 800, 750 to 1700, 280 to 2600, 600 to 1000)

    /** Vowels as two tones on a hum each, slid into each other: what a voice is to the shape, without a recording of anybody. */
    private fun say(vowels: List<Pair<Int, Int>>, pitch: Double = 120.0, slow: Double = 1.0, loud: Double = 6_000.0, seed: Int = 1): ShortArray {
        val random = Random(seed)
        val each = (rate * 0.18 * slow).toInt()
        return ShortArray(each * vowels.size) { i ->
            val at = i.toDouble() / each
            val v = vowels[at.toInt()]
            val next = vowels.getOrElse(at.toInt() + 1) { v }
            val t = ((at - at.toInt()) * 2 - 1).coerceAtLeast(0.0)
            val f1 = v.first + (next.first - v.first) * t
            val f2 = v.second + (next.second - v.second) * t
            var sum = 0.0
            for (h in 1..28) { val hz = h * pitch; sum += (1 / (1 + sq((hz - f1) / 90)) + 0.6 / (1 + sq((hz - f2) / 130)) + 0.01) * sin(2 * PI * hz * i / rate) }
            (sum * loud / 2 + random.nextInt(-20, 21)).toInt().coerceIn(-32_000, 32_000).toShort()
        }
    }
    private fun sq(x: Double) = x * x
    private fun room(seconds: Double, seed: Int = 5) = Random(seed).let { r -> ShortArray((rate * seconds).toInt()) { r.nextInt(-20, 21).toShort() } }
    private fun taught(): VoicePrint {
        val lesson = VoiceLesson()
        listOf(1.0, 1.08, 0.94).forEachIndexed { i, slow -> assertEquals(VoiceLesson.Take.Learned, lesson.add(room(0.4) + say(name, 118.0 + i * 3, slow, seed = i) + room(0.4))) }
        assertTrue(lesson.done)
        return lesson.print()
    }
    private fun hears(print: VoicePrint, sound: ShortArray, careful: Boolean = false) =
        VoiceMatcher(print).let { m -> sound.toList().chunked(1_600).any { m.hears(it.toShortArray(), careful) } }

    @Test fun itHearsTheSameWordsAgainAndNotOtherOnes() {
        val print = taught()
        assertTrue(hears(print, room(1.0) + say(name, 122.0, 1.03, seed = 9) + room(1.0)))
        assertTrue("quieter", hears(print, room(1.0) + say(name, 119.0, loud = 1_500.0) + room(1.0)))
        assertTrue("on a locked phone too", hears(print, room(1.0) + say(name, 121.0) + room(1.0), careful = true))
        assertFalse(hears(print, room(1.0) + say(other, 122.0) + room(1.0)))
        assertFalse("half of it", hears(print, room(1.0) + say(name.take(2), 122.0) + room(1.0)))
        assertFalse(hears(print, room(3.0)))
    }

    @Test fun aBadTakeIsOnlyAskedForAgain() {
        val lesson = VoiceLesson()
        assertEquals(VoiceLesson.Take.TooShort, lesson.add(room(1.0) + say(name, slow = 0.2) + room(1.0)))
        assertEquals(VoiceLesson.Take.TooLong, lesson.add(say(name + name + name + name + name)))
        assertEquals(VoiceLesson.Take.TooShort, lesson.add(ShortArray(0)))
        assertEquals(VoiceLesson.Take.TooShort, lesson.add(ShortArray(rate)))
        assertEquals(0, lesson.count)
        lesson.add(say(listOf(300 to 700, 300 to 700)))
        assertEquals("one of two is wrong, the newer one stays", VoiceLesson.Take.Different, lesson.add(say(name)))
        assertEquals(1, lesson.count)
        assertEquals(VoiceLesson.Take.Learned, lesson.add(say(name, 123.0)))
    }

    @Test fun theCheckTakesTheSamePhraseAndRefusesAnother() {
        val print = taught()
        assertNotNull(VoiceLesson().check(print, room(0.4) + say(name, 121.0) + room(0.4)))
        assertNull(VoiceLesson().check(print, room(0.4) + say(other, 121.0) + room(0.4)))
        assertNull(VoiceLesson().check(print, ShortArray(0)))
    }

    @Test fun itIsTheSameAfterSaving() {
        val print = taught()
        val back = checkNotNull(VoicePrint.read(print.save()))
        assertEquals(print, back)
        assertTrue(hears(back, room(1.0) + say(name, 122.0) + room(1.0)))
        for (broken in listOf("", "2", "1 0.3 AAAA", "2 0.3", "2 x AAAA", "2 0.3 AAAA", "2 0.3 !!", "2 NaN ${print.save().substringAfterLast(' ')}", print.save().dropLast(9), "2 0.3 " + "A".repeat(128))) assertNull(broken.take(20), VoicePrint.read(broken))
    }

    /** The numbers come from the original network, run on the same sound. */
    @Test fun theNetworkSaysWhatTheOriginalSays() {
        val sound = ShortArray(24_000) { t ->
            val hum = 4_000 * sin(2 * PI * (200 + t * 0.01) * t / 16_000) * sq(sin(PI * t / 6_000))
            (hum + 1_500 * sin(2 * PI * 1_700 * t / 16_000) * sq(sin(PI * t / 9_000))).roundToInt().toShort()
        }
        val rows = VoiceShape().pass(sound)
        assertEquals(9, rows.size)
        val some = intArrayOf(0, 1, 2, 30, 60, 95)
        assertArrayEquals(floatArrayOf(-0.1176f, 0.0563f, -0.0476f, 0.2101f, 0.0744f, -0.1457f), some.map { rows.first()[it] }.toFloatArray(), 0.004f)
        assertArrayEquals(floatArrayOf(-0.0430f, -0.0886f, 0.0810f, 0.0103f, -0.0529f, -0.1823f), some.map { rows.last()[it] }.toFloatArray(), 0.004f)
    }

    @Test fun howTheSoundIsCutDoesNotMatter() {
        val sound = room(0.2) + say(name) + room(0.2)
        val whole = VoiceShape().pass(sound)
        val parts = VoiceShape().let { s -> sound.toList().chunked(777).flatMap { s.pass(it.toShortArray()) } }
        assertEquals(whole.size, parts.size)
        whole.zip(parts).forEach { (a, b) -> assertArrayEquals(a, b, 0f) }
    }

    @Test fun aPhraseIsCutOutWholeAndMachinesAreNot() {
        val cutter = TakeCutter()
        fun pass(sound: ShortArray) = sound.toList().chunked(1_600).mapNotNull { cutter.pass(it.toShortArray()) }
        assertTrue(pass(room(3.0)).isEmpty())
        val one = pass(say(name) + room(1.0)).single()
        assertTrue("${one.size}", one.size in say(name).size..say(name).size + 9 * 1_600 + 1_600)
        assertEquals("two words with a breath between", 1, pass(say(name.take(2)) + room(0.3) + say(name.drop(2)) + room(1.0)).size)
        val hum = pass(ShortArray(rate * 12) { (sin(2 * PI * 100 * it / rate) * 900).toInt().toShort() })
        assertEquals("a machine counts once at most", 1, hum.size)
        assertEquals("and a voice above it still does", 1, pass(say(name, loud = 12_000.0) + ShortArray(rate) { (sin(2 * PI * 100 * it / rate) * 900).toInt().toShort() }).size)
    }
}
