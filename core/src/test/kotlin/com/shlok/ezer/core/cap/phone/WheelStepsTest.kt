package com.shlok.ezer.core.cap.phone

import com.shlok.ezer.core.engine.phone.WheelSteps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelStepsTest {
    
    private class Wheel(val values: List<String>, var index: Int, val wrap: Boolean, val perAction: Int = 1, val forwardIsNext: Boolean = true) {
        fun step(forward: Boolean) {
            val d = (if (forward == forwardIsNext) 1 else -1) * perAction
            index = if (wrap) Math.floorMod(index + d, values.size) else (index + d).coerceIn(0, values.size - 1)
        }
        val current get() = values[index]
        fun visible(): List<String> = (-2..2).mapNotNull { o ->
            val i = index + o
            if (wrap) values[Math.floorMod(i, values.size)] else values.getOrNull(i)
        }
    }

    
    private fun run(w: Wheel, target: String, cap: Int = 80): Pair<WheelSteps.Step, Int> {
        val s = WheelSteps(target, cap)
        var guard = 0
        while (guard++ < 500) {
            when (val step = s.next(w.current, w.visible())) {
                is WheelSteps.Step.Act -> repeat(step.count) { w.step(step.forward) }
                else -> return step to s.actions
            }
        }
        error("did not stop")
    }

    private val minutes = (0..59).map { "%02d".format(it) }

    @Test fun numberPickerReaches40From0TheShortWayRound() {
        val w = Wheel(minutes, 0, wrap = true)
        val (step, actions) = run(w, "40")
        assertEquals(WheelSteps.Step.Done, step)
        assertEquals("40", w.current)
        assertEquals(20, actions)
    }

    @Test fun nonWrappingWheelGoesTheLongWay() {
        val w = Wheel(minutes, 0, wrap = false)
        val (step, actions) = run(w, "40")
        assertEquals(WheelSteps.Step.Done, step)
        assertEquals(40, actions)
    }

    @Test fun alreadyThereDoesNothing() {
        val w = Wheel(minutes, 9, wrap = true)
        assertEquals(WheelSteps.Step.Done to 0, run(w, "9"))
    }

    @Test fun wheelWhoseForwardDecreasesIsCalibrated() {
        val w = Wheel(minutes, 10, wrap = false, forwardIsNext = false)
        val (step, actions) = run(w, "15")
        assertEquals(WheelSteps.Step.Done, step)
        assertEquals("15", w.current)
        assertTrue("$actions", actions <= 15)
    }

    
    @Test fun stuckWrappingWheelIsNotAtItsEnd() {
        val s = WheelSteps("40")
        val visible = listOf("58", "59", "00", "01", "02")
        assertTrue(s.next("00", visible) is WheelSteps.Step.Act)
        assertEquals(WheelSteps.Step.Stop("not_moving"), s.next("00", visible))
    }

    @Test fun valueBeyondTheEndStops() {
        val hours = (0..23).map { "$it" }
        val w = Wheel(hours, 20, wrap = false)
        val (step, _) = run(w, "30")
        assertEquals(WheelSteps.Step.Stop("at_end"), step)
        assertEquals("23", w.current)
    }

    @Test fun pageSizedStepsThatOvershootStop() {
        val w = Wheel(minutes, 0, wrap = false, perAction = 7)
        val (step, _) = run(w, "40")
        assertEquals(WheelSteps.Step.Stop("overshoot"), step)
    }

    @Test fun textListScansThenReverses() {
        val cities = listOf("Berlin", "Chicago", "Seattle", "Austin", "Denver", "Miami", "Portland", "Phoenix")
        val w = Wheel(cities, 5, wrap = false)
        val (step, _) = run(w, "Berlin")
        assertEquals(WheelSteps.Step.Done, step)
        assertEquals("Berlin", w.current)
    }

    @Test fun textMissingFromBothEndsStops() {
        val w = Wheel(listOf("AM", "PM"), 0, wrap = false)
        val (step, _) = run(w, "Evening")
        assertEquals(WheelSteps.Step.Stop("at_end"), step)
    }

    @Test fun capLimitsTheActions() {
        val w = Wheel((0..2000).map { "$it" }, 0, wrap = false)
        val (step, actions) = run(w, "1500", cap = 80)
        assertEquals(WheelSteps.Step.Stop("cap"), step)
        assertEquals(80, actions)
    }

    @Test fun unreadableValueStops() {
        assertEquals(WheelSteps.Step.Stop("unknown_value"), WheelSteps("9").next(null))
    }
}
