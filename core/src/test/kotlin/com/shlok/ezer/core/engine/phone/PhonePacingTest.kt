package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.engine.action.OutwardPacing
import com.shlok.ezer.core.engine.screen.IdleScroll
import com.shlok.ezer.core.engine.screen.PlacePace
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.PageLimitReached
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.TextField
import com.shlok.ezer.core.tool.FakeScreen
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PhonePacingTest {
    @Test fun aClockThatWasSetBackDoesNotMakeTheStayLonger() {
        val pacing = AppPacing.human(Random(1)).apply { noteAction("a", 1_000_000, newScreen = true) }
        val whole = pacing.waitBefore(1_000_000)
        assertEquals(whole, pacing.waitBefore(5))
        assertEquals(0, pacing.waitBefore(1_000_000 + whole))
    }

    @Test fun aHugeScreenDoesNotOverflowTheReadingTime() {
        val pacing = AppPacing.human(Random(1)).apply { noteAction("a", 0, newScreen = true, tempo = AppTempo.CAREFUL) }
        assertTrue(pacing.waitBefore(0, Int.MAX_VALUE) in 1..AppPacing.Limits.CAREFUL.maxDwellMs)
    }

    @Test fun oneCarefulAppDoesNotSlowDownTheOthers() {
        val plan = AppPacePlan(OperatingPace.FAST, mapOf("careful.app" to OperatingPace.HUMAN))
        assertTrue(plan.appPacing().paced)
        val gaps = plan.outwardPacing(Random(2)).apply { noteDone("quick.app", 0); noteDone("careful.app", 0) }
        assertEquals(0, gaps.waitBefore("quick.app", 1))
        assertTrue(gaps.waitBefore("careful.app", 1) > 0)
        assertSame(OutwardPacing.Off, AppPacePlan(OperatingPace.FAST).outwardPacing())
        assertSame(TypingPacing.Instant, OperatingPace.FAST.typing(PlacePace.CAREFUL))
    }

    @Test fun charactersMadeOfSeveralStayWhole() {
        val text = "\uD83C\uDDEE\uD83C\uDDF3\uD83C\uDDE9\uD83C\uDDEAa\u200D"
        assertEquals(listOf(0, 4, 8), TypingPacing.units(text))
        repeat(300) { seed ->
            val r = Random(seed)
            val parts = listOf("a", " ", "\u4F60", "\u597D", "\uD83D\uDC4D\uD83C\uDFFD", "e\u0301", "9", ".", "\uD55C")
            val typed = (0..r.nextInt(120)).joinToString("") { parts.random(r) }
            val steps = TypingPacing.human(r).plan(typed)
            assertEquals(typed.length, steps.last().end)
            assertTrue(steps.zipWithNext().all { (a, b) -> a.end < b.end } && steps.all { it.end == typed.length || it.end in TypingPacing.units(typed) })
            assertTrue(steps.size <= 40 && steps.sumOf { it.delayMs } <= 6_000)
        }
        assertTrue(TypingPacing.human(Random(1)).plan("").isEmpty())
    }

    @Test fun aFieldThatRefusesOneBitGetsTheWholeText() = runTest {
        var reads = 0
        val field = object : TextField { override fun read() = if (++reads < 3) last else "changed"; var last = ""; override fun write(text: String): Boolean { last = text; return true } }
        assertFalse(TypingPacing.human(Random(1)).leadIn(field, "hello") {})
        assertEquals("hel", field.last)
    }

    @Test fun everyStrokeStartsAndEndsWhereItShouldAndStaysOnTheScreen() {
        repeat(2_000) { seed ->
            val r = Random(seed)
            val path = List(r.nextInt(2, 6)) { r.nextInt(1080).toDouble() to r.nextInt(2400).toDouble() }
            val ms = r.nextLong(50, 5_001)
            for (pacing in listOf(GesturePacing.Instant, GesturePacing.human(r))) {
                val points = pacing.stroke(path, ms, bow = true, bounds = 1080 to 2400).points
                assertEquals(path.first(), points.first().x to points.first().y)
                assertEquals(path.last(), points.last().x to points.last().y)
                assertTrue(points.zipWithNext().all { (a, b) -> b.t >= a.t } && points.size <= 600)
                assertTrue(points.all { it.x in 0.0..1079.0 && it.y in 0.0..2399.0 })
            }
        }
        assertEquals(listOf(0L, 300L), GesturePacing.Instant.stroke(listOf(5.0 to 5.0, 5.0 to 5.0), 300).points.map { it.t })
    }

    @Test fun aDragStopsBeforeTheFingerLeavesAndAThrowDoesNot() {
        fun last(ms: Long) = GesturePacing.human(Random(4)).stroke(listOf(0.0 to 0.0, 0.0 to 1_000.0), ms).points.takeLast(2)
            .let { (a, b) -> hypot(b.x - a.x, b.y - a.y) / maxOf(1, b.t - a.t) * ms / 1_000 }
        assertTrue(last(1_500) < 0.2)
        assertTrue(last(300) > 0.7)
        repeat(500) { val (x, y) = GesturePacing.human(Random(it)).within(0, 0, 200, 23); assertTrue(abs(x - 100) <= 12); assertEquals(11, y) }
    }

    private class Moves(private val works: Boolean) : ScreenPort by FakeScreen() {
        var moved = 0
        override suspend fun idleScroll(fraction: Double): Boolean { moved++; if (!works) error("gone"); return true }
        override suspend fun back(): ActionResult = ActionResult.Ok()
    }

    @Test fun theStayIsWaitedOutEvenIfTheScreenCannotBeMoved() = runTest {
        for (works in listOf(true, false)) {
            var told = 0
            val dwell = AppDwell(AppPacing.human(Random(5)), { AppTempo.CAREFUL }, idle = IdleScroll(Random(6)), clock = { testScheduler.currentTime }).apply { onIdleScroll = { told++ } }
            dwell.after("a", newScreen = true)
            val from = currentTime
            val port = Moves(works)
            val dwelt = dwell.before("a", port = port)
            assertEquals(dwelt.waitMs, currentTime - from)
            assertEquals(if (works) port.moved else 0, dwelt.idleScrolls)
            assertEquals(dwelt.idleScrolls, told)
            assertEquals(AppDwell.Dwelt(0, 0), dwell.before("a", port = port))
        }
    }

    @Test fun theLimitOnlyStopsWhatOpensAnotherScreen() = runTest {
        val dwell = AppDwell(AppPacing(Random(1), screenCap = 2), capped = { it == "slow" }, clock = { testScheduler.currentTime })
        repeat(2) { dwell.after("slow", newScreen = true) }
        val stop = assertThrows(PageLimitReached::class.java) { kotlinx.coroutines.runBlocking { dwell.before("slow") } }
        assertEquals(PageLimitReached.Scope.APP_SCREENS, stop.scope)
        assertTrue(dwell.before("slow", gate = false).waitMs > 0)
        dwell.outwardEnd("slow", done = false)
        assertThrows(PageLimitReached::class.java) { kotlinx.coroutines.runBlocking { dwell.before("slow") } }
        dwell.outwardEnd("slow", done = true)
        dwell.before("slow")
    }
}
