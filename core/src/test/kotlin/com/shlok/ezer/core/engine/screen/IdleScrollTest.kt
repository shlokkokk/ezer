package com.shlok.ezer.core.engine.screen

import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IdleScrollTest {
    @Test fun aPlanStaysWithinItsLimits() = repeat(20_000) { seed ->
        val r = Random(seed); val limits = IdleScroll.Limits(); val wait = r.nextLong(3_000, 60_000)
        val steps = IdleScroll(Random(seed), limits).plan(wait)
        assertTrue("$steps", steps.isNotEmpty() && steps.size <= limits.count.last && steps.sumOf { abs(it.fraction) } <= limits.maxTotal + 1e-9)
        var down = 0.0
        for (s in steps) { down += s.fraction; assertTrue("$steps", down in -1e-9..limits.maxNet + 1e-9 && abs(s.fraction) <= limits.stepFraction.endInclusive) }
        assertTrue("$steps", steps.first().atMs >= limits.leadMs && steps.last().atMs <= wait - limits.tailMs && steps.zipWithNext().all { (a, b) -> b.atMs - a.atMs >= limits.gapMs })
    }

    @Test fun aShortWaitStaysStill() {
        assertEquals(emptyList<IdleScroll.Step>(), IdleScroll(Random(1)).plan(2_999))
        assertEquals(emptyList<IdleScroll.Step>(), IdleScroll(Random(1), IdleScroll.Limits(minWaitMs = 0)).plan(1_999))
        assertEquals(1, IdleScroll(Random(1), IdleScroll.Limits(minWaitMs = 0)).plan(2_000).size)
    }

    @Test fun someGoUpAgainAndPlansDiffer() {
        val all = List(500) { IdleScroll(Random(it)).plan(20_000) }
        assertTrue(all.any { p -> p.any { it.fraction < 0 } } && all.toSet().size > 400 && all.map { it.size }.toSet() == setOf(1, 2, 3))
    }
}
