package com.shlok.ezer.voice.wake

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WakeLessonsTest {
    private var clock = 1_000L
    private val seen = mutableListOf<LessonStep>()

    private fun word(from: Int, to: Int) = ShortArray(9_600) { i ->
        val hz = from + (to - from) * i / 9_600.0
        ((1..12).sumOf { h -> sin(2 * PI * 125 * h * i / 16_000) / (1 + ((125 * h - hz) / 120).let { it * it }) } * 5_000).toInt().toShort()
    }
    private val room = Random(3).let { r -> ShortArray(16_000) { r.nextInt(-15, 16).toShort() } }

    private fun run(vararg said: ShortArray): Any? {
        val chunks = (listOf(room) + said.flatMap { listOf(it, room) }).flatMap { it.toList() }.chunked(1_600).iterator()
        val lessons = WakeLessons({ null }, { clock })
        val print = lessons.teach {
            seen += lessons.step.value
            clock += 100
            if (chunks.hasNext()) chunks.next().toShortArray() else null
        }
        seen += lessons.step.value
        return print
    }
    private fun steps() = seen.fold(listOf<LessonStep>()) { all, s -> if (all.lastOrNull() == s) all else all + s }

    @Test fun threeTimesAndOnceMoreAndItWorks() {
        val hey = word(300, 1_400)
        assertNotNull(run(hey, hey, hey, hey))
        assertEquals(listOf(LessonStep.Starting, LessonStep.Say(0), LessonStep.Say(1), LessonStep.Say(2), LessonStep.Say(3), LessonStep.Works), steps())
    }

    @Test fun anotherWordIsAskedForAgainAndTheLessonGoesOn() {
        val hey = word(300, 1_400)
        val no = word(1_400, 250)
        assertNotNull(run(hey, hey, no, hey, no, hey))
        assertEquals(
            listOf(LessonStep.Say(2), LessonStep.Say(2, LessonHint.Different), LessonStep.Say(3), LessonStep.Say(3, LessonHint.Different), LessonStep.Works), steps().drop(3),
        )
    }

    @Test fun silenceGetsAHintAndThenTheMicrophoneIsFreeAgain() {
        assertNull(run(*Array(40) { room }))
        assertEquals(listOf(LessonStep.Starting, LessonStep.Say(0), LessonStep.Say(0, LessonHint.Louder), LessonStep.Nobody), steps())
    }

    @Test fun aLostMicrophoneIsSaid() {
        assertNull(run(word(300, 1_400)))
        assertEquals(LessonStep.NoMic, seen.last())
        assertNull(WakeLessons({ null }, { clock }).let { l -> l.run().also { assertEquals(LessonStep.NoMic, l.step.value) } })
    }
}
