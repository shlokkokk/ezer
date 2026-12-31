package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.screen.uistate.SkipNode
import com.shlok.ezer.core.screen.uistate.SkipScan
import kotlin.math.roundToInt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.cap.phone.GesturePacing as OldGesture
import com.shlok.ezer.core.cap.phone.SplashAd as OldAd
import com.shlok.ezer.core.cap.phone.TypingPacing as OldTyping
import com.shlok.ezer.core.cap.phone.WheelDrags as OldDrags
import com.shlok.ezer.core.cap.phone.WheelMath as OldMath
import com.shlok.ezer.core.cap.phone.WheelSteps as OldSteps

/** The small parts of the phone tools next to the ones they replace. */
class PhonePiecesOldNewTest {
    @Test fun wheelLabelsAreReadTheSame() {
        val r = Random(5)
        val words = listOf("Selected", "AM", "PM", "May", "h", "o'clock", "New York", "x")
        repeat(20_000) {
            fun label() = List(r.nextInt(1, 4)) { if (r.nextInt(3) == 0) words.random(r) else "%02d".format(r.nextInt(70)).let { n -> if (r.nextBoolean()) n.trimStart('0') else n } }.joinToString(listOf(" ", ", ", ":", " (").random(r))
            val a = label(); val b = label()
            assertEquals(a, OldMath.number(a), WheelMath.number(a))
            assertEquals(a, OldMath.clean(a), WheelMath.clean(a))
            assertEquals(a, OldMath.segments(a), WheelMath.segments(a))
            assertEquals(a, OldMath.numericTarget(a), WheelMath.numericTarget(a))
            assertEquals("$a, $b", OldMath.moved(a, b, null), WheelMath.moved(a, b, null))
            val size = listOf(60, 24, 12, 31).random(r); val from = r.nextInt(size)
            val shown = (0 until r.nextInt(3, 7)).map { "${(from + it) % size}" }
            assertEquals("$shown", OldMath.modulus(shown), WheelMath.modulus(shown))
            val want = "${r.nextInt(size)}"; val at = r.nextInt(-1, 7)
            assertEquals("$shown $at $want", OldMath.stepsTo(shown, at, want), WheelMath.stepsTo(shown, at, want))
        }
    }

    @Test fun wheelPlacesAreFoundTheSame() {
        val r = Random(6)
        repeat(20_000) {
            var y = 0
            val rows = List(r.nextInt(1, 8)) { y += r.nextInt(5, 31); y }
            val at = r.nextInt(rows.size)
            assertEquals("$rows $at", OldMath.column(rows.map { OldMath.Item("$it", 1, it) }, at).map { it.text }, WheelMath.column(rows.map { WheelMath.Item("$it", 1, it) }, at).map { it.text })
            assertEquals("$rows", OldMath.itemHeight(rows), WheelMath.itemHeight(rows))
            val middle = r.nextInt(0, 200); val height = r.nextInt(1, 40)
            assertEquals("$rows $middle $height", OldMath.selected(rows, middle, height), WheelMath.selected(rows, middle, height))
            val (steps, tall, most) = Triple(r.nextInt(-20, 20), r.nextInt(-3, 50), r.nextInt(200))
            assertEquals(OldMath.drags(steps, tall, most), WheelMath.drags(steps, tall, most))
            val x = r.nextInt(440, 560); val gap = r.nextInt(50, 200)
            assertEquals(OldMath.looksLikeWheel(listOf(0, 100, 100 + gap).map { OldMath.Item("$it", x, it) }, 400, 600), WheelMath.looksLikeWheel(listOf(0, 100, 100 + gap).map { WheelMath.Item("$it", x, it) }, 400, 600))
        }
    }

    private class Wheel(r: Random) {
        val size = listOf(60, 24, 12, 31, 11).random(r)
        val wrap = r.nextBoolean()
        val values = if (r.nextInt(5) == 0) (0 until size).map { "n" + ('a' + it % 26) + ('a' + it / 26) } else (0 until size).map { "$it" }
        val target = values.random(r)
        val start = r.nextInt(size)
        val radius = r.nextInt(1, 4)
        val row = listOf(80, 80, 120, 50).random(r)
        /** How far apart the items look, which is not always how far one has to drag. */
        val apart = if (r.nextBoolean()) row else 80
        val dead = r.nextInt(5).let { if (it > 2) it - 2 else 0 }
        fun shown(at: Int) = (-radius..radius).mapNotNull { o -> (if (wrap) values[Math.floorMod(at + o, size)] else values.getOrNull(at + o))?.let { it to o } }
        fun go(at: Int, by: Int) = if (wrap) Math.floorMod(at + by, size) else (at + by).coerceIn(0, size - 1)
    }

    private data class Turn(val rows: Int, val done: Boolean)

    /** Whether the wheel got there. */
    private fun Wheel.drag(next: (List<String>, Int, List<Int>, Int) -> Turn?): Boolean {
        var at = start; var dragged = 0; var stuck = dead
        repeat(60) {
            val shown = shown(at)
            val turn = next(shown.map { it.first }, shown.indexOfFirst { it.second == 0 }, shown.map { 300 + apart * it.second }, dragged) ?: return false
            if (turn.done) { assertEquals(target, values[at]); return true }
            dragged = turn.rows
            if (stuck > 0) stuck-- else at = go(at, (dragged / row.toDouble()).roundToInt())
        }
        return false
    }

    @Test fun draggedWheelsGetThereAtLeastAsOften() {
        var lost = 0; var won = 0; var both = 0
        repeat(10_000) { seed ->
            val w = Wheel(Random(seed))
            val old = OldDrags(w.target, 80, 5, 3); val new = WheelDrags(w.target, 80)
            val a = w.drag { i, s, c, d -> when (val x = old.next(i, s, c, d)) { is OldDrags.Step.Drag -> Turn((x.steps * old.itemHeight * x.boost).roundToInt(), false); is OldDrags.Step.Done -> Turn(0, true); else -> null } }
            val b = w.drag { i, s, c, d -> when (val x = new.next(i, s, c, d)) { is WheelDrags.Step.Drag -> Turn((x.steps * new.itemHeight * x.boost).roundToInt(), false); WheelDrags.Step.Done -> Turn(0, true); else -> null } }
            if (a && b) both++ else if (a) lost++ else if (b) won++
        }
        assertTrue("both $both, only old $lost, only new $won", both > 7_000 && lost < 30 && won > 10 * lost)
    }

    @Test fun steppedWheelsGetThereAtLeastAsOftenWithNoMoreSteps() {
        var lost = 0; var won = 0; var oldActs = 0; var newActs = 0
        repeat(10_000) { seed ->
            val w = Wheel(Random(seed)); val back = seed % 4 == 0
            fun run(next: (String, List<String>) -> Pair<Boolean, Int>?): Boolean {
                var at = w.start
                while (true) {
                    val (forward, count) = next(w.values[at], w.shown(at).map { it.first }) ?: return w.values[at] == w.target
                    repeat(count) { at = w.go(at, if (forward != back) 1 else -1) }
                }
            }
            val old = OldSteps(w.target, 80, 5); val new = WheelSteps(w.target)
            val a = run { v, s -> (old.next(v, s) as? OldSteps.Step.Act)?.let { it.forward to it.count } }
            val b = run { v, s -> (new.next(v, s) as? WheelSteps.Step.Act)?.let { it.forward to it.count } }
            if (a && !b) lost++ else if (b && !a) won++ else if (a) { oldActs += old.actions; newActs += new.actions }
        }
        assertTrue("only old $lost, only new $won, steps $oldActs, $newActs", lost < 10 && won > 100 && newActs <= oldActs * 1.02)
    }

    @Test fun skipButtonsAreRecognisedTheSame() {
        val r = Random(7)
        val parts = listOf("Skip", "skip", "ad", "ads", "Close", "3", "12", "s", "sec", "intro", "now")
        repeat(20_000) {
            val text = List(r.nextInt(1, 5)) { parts.random(r) }.joinToString(listOf("", " ", " | ", "(").random(r))
            // The old one gave up on a long countdown, such as "12sec Close ads".
            if (text.count { it.isLetterOrDigit() } <= 12) assertEquals(text, OldAd.isSkipText(text), SplashAd.isSkipText(text))
            val box = listOf(r.nextInt(300), r.nextInt(300)).let { (x, y) -> listOf(x, y, x + r.nextInt(-3, 700), y + r.nextInt(-3, 250)) }
            val scan = SkipScan(listOf("app", "other", null).random(r), listOf(SkipNode(1, listOf("", "Skip", "x").random(r), listOf(null, "a:id/btn_skip", "a:id/close_ad", "a:id/ok").random(r), box, 1, 1)), 1, 1)
            assertEquals("$scan", OldAd.pick(scan, "app"), SplashAd.pick(scan, "app"))
        }
    }

    @Test fun pacesAreInTheSameRange() {
        fun mean(of: (Random) -> Long) = (0 until 3_000).map { of(Random(it)) }.average()
        for (text in listOf("Hello there, how are you?", "x".repeat(300), "\u4F60\u597D".repeat(9))) {
            val old = mean { r -> OldTyping.human(r).plan(text).sumOf { it.delayMs } }
            val new = mean { r -> TypingPacing.human(r).plan(text).sumOf { it.delayMs } }
            assertEquals(text, old, new, old * 0.08)
        }
        val path = listOf(500.0 to 1800.0, 500.0 to 700.0)
        for (ms in listOf(300L, 1_500L)) assertEquals(mean { OldGesture.human(it).stroke(path, ms).durationMs }, mean { GesturePacing.human(it).stroke(path, ms).durationMs }, ms * 0.02)
    }
}
