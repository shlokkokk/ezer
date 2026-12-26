package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.engine.phone.WheelMath.Item
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelTest {
    @Test fun aNumberCountsOnlyAsAWhole() {
        assertFalse(WheelMath.matches("11 January", "1 January"))
        assertFalse(WheelMath.matches("Room 12", "Room 1"))
        assertTrue(WheelMath.matches("Selected, 1 January", "1 january"))
        assertFalse(WheelMath.matches("5", ""))
        assertNull(WheelMath.number("12345678"))
    }

    @Test fun aWheelMayHaveOnlyEveryFifthMinute() {
        assertEquals(60, WheelMath.modulus(listOf("50", "55", "0")))
        assertEquals(-3, WheelMath.stepsTo(listOf("30", "35", "40"), 1, "20"))
        assertEquals(2, WheelMath.stepsTo(listOf("50", "55", "00"), 1, "5"))
        assertEquals(31, WheelMath.modulus(listOf("30", "31", "1")))
        assertEquals(24, WheelMath.modulus(listOf("1", "0", "23")))
        assertNull(WheelMath.modulus(listOf("9", "8", "7")))
    }

    @Test fun theNearestOfTwoEqualItemsCounts() {
        assertEquals(0, WheelMath.stepsTo(listOf("PM", "AM", "PM"), 2, "PM"))
        assertEquals(1, WheelMath.stepsTo(listOf("PM", "PM", "AM", "PM"), 2, "PM")?.let { kotlin.math.abs(it) })
    }

    @Test fun theLastDayOfAMonthIsNoZero() {
        assertEquals("31", WheelMath.between("30", "1"))
        assertEquals("28", WheelMath.between("27", "1"))
        assertEquals("0", WheelMath.between("23", "1"))
        assertEquals("00 min", WheelMath.between("59 min", "01 min"))
        assertEquals("-2", WheelMath.between("-3", "-1"))
        assertNull(WheelMath.between("2", "3"))
    }

    @Test fun nothingBreaksOnAnEmptyWheel() {
        assertEquals(-1, WheelMath.selectedIndex(emptyList(), 5, 5))
        assertNull(WheelMath.stepsTo(emptyList(), 0, "5"))
        assertFalse(WheelMath.looksLikeWheel(emptyList(), 0, 0))
        assertEquals(emptyList<Item>(), WheelMath.column(emptyList(), 0))
        assertEquals(WheelDrags.Step.Stop("unknown_value"), WheelDrags("5", 80).next(emptyList(), -1))
        assertEquals(WheelSteps.Step.Stop("unknown_value"), WheelSteps("5").next(null))
    }

    /** Drags until it stops, on a wheel that shows [radius] values on either side. Returns the reason, the value and the drags. */
    private fun drag(values: List<String>, start: Int, target: String, wrap: Boolean, radius: Int = 1, row: Int = 80, dead: Int = 0, down: Boolean = false): Triple<WheelDrags.Step, String, Int> {
        val plan = WheelDrags(target, 80)
        var at = start; var dragged = 0; var stuck = dead; var drags = 0
        fun value(i: Int) = if (wrap) values[Math.floorMod(i, values.size)] else values.getOrNull(i)
        while (true) {
            val shown = (-radius..radius).mapNotNull { o -> value(if (down) at - o else at + o)?.let { it to o } }
            val step = plan.next(shown.map { it.first }, shown.indexOfFirst { it.second == 0 }, shown.map { 300 + it.second * row }, dragged)
            if (step !is WheelDrags.Step.Drag) return Triple(step, value(at)!!, drags)
            drags++
            dragged = (step.steps * plan.itemHeight * step.boost).roundToInt()
            if (stuck > 0) { stuck--; continue }
            val rows = (dragged / row.toDouble()).roundToInt() * if (down) -1 else 1
            at = if (wrap) Math.floorMod(at + rows, values.size) else (at + rows).coerceIn(values.indices)
        }
    }

    private val minutes = (0..59).map { "%02d".format(it) }

    @Test fun aDragLearnsTheHeightEvenPastTheEndOfTheWheel() {
        for (row in listOf(50, 80, 120)) for (down in listOf(false, true)) for (radius in 1..3) {
            val (step, value, drags) = drag(minutes, 57, "20", wrap = true, radius = radius, row = row, down = down)
            assertEquals("row $row down $down radius $radius", "Done 20", "${step.toString().take(4)} $value")
            assertTrue("$drags", drags <= 5)
        }
    }

    @Test fun theHeightIsTakenFromWhatIsShown() {
        val plan = WheelDrags("20", 80)
        plan.next(listOf("56", "57", "58"), 1, listOf(250, 300, 350))
        assertEquals(50, plan.itemHeight)
    }

    @Test fun aValueThatIsNotOnTheWheelEndsAtOnceWhenTheWholeWheelIsKnown() {
        assertEquals(WheelDrags.Step.Stop("at_end") to 0, drag(minutes, 59, "75", wrap = true).let { it.first to it.third })
        assertEquals(WheelDrags.Step.Stop("at_end"), drag((1..9).map { "$it" }, 3, "12", wrap = false).first)
        assertEquals(WheelDrags.Step.Stop("not_moving"), drag(minutes, 5, "20", wrap = true, dead = 99).first)
    }

    @Test fun aLongListOfNamesIsSearchedToBothEnds() {
        val names = (0..24).map { "n" + ('a' + it) + "x" }
        assertEquals("nbx", drag(names, 12, "nbx", wrap = false, radius = 2).second)
        assertEquals("nyx", drag(names, 12, "nyx", wrap = false, radius = 2).second)
        assertEquals(WheelDrags.Step.Stop("at_end"), drag(names, 12, "zzz", wrap = false, radius = 2).first)
    }

    /** The same with a wheel that takes steps. */
    private fun step(values: List<String>, start: Int, target: String, wrap: Boolean, per: Int = 1, back: Boolean = false, radius: Int = 1): Pair<WheelSteps.Step, String> {
        val plan = WheelSteps(target)
        var at = start
        while (true) {
            val shown = (-radius..radius).mapNotNull { o -> if (wrap) values[Math.floorMod(at + o, values.size)] else values.getOrNull(at + o) }
            val step = plan.next(values[at], if (radius == 0) emptyList() else shown)
            if (step !is WheelSteps.Step.Act) return step to values[at]
            assertTrue(plan.actions <= 80)
            repeat(step.count) { at += if (step.forward != back) per else -per; at = if (wrap) Math.floorMod(at, values.size) else at.coerceIn(values.indices) }
        }
    }

    @Test fun stepsFindEveryValueInEitherDirection() {
        for (back in listOf(false, true)) for (wrap in listOf(false, true)) for (target in listOf("00", "07", "29", "59")) {
            assertEquals("back $back wrap $wrap", WheelSteps.Step.Done to target, step(minutes, 31, target, wrap, back = back))
        }
        assertEquals(WheelSteps.Step.Done to "2", step((0..23).map { "$it" }, 23, "2", wrap = true, radius = 0))
        assertEquals(WheelSteps.Step.Done to "20", step((0..55 step 5).map { "$it" }, 1, "20", wrap = true, radius = 2))
        assertEquals(WheelSteps.Step.Done to "40", step(minutes, 0, "40", wrap = true, per = 2))
        assertEquals(WheelSteps.Step.Done to "nax", step((0..9).map { "n" + ('a' + it) + "x" }, 5, "nax", wrap = false, back = true))
        assertEquals(WheelSteps.Step.Stop("at_end"), step(minutes, 59, "75", wrap = true).first)
    }
}
