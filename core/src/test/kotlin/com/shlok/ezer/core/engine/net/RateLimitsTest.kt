package com.shlok.ezer.core.engine.net

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class RateLimitsTest {
    private fun TestScope.limits() = RateLimits { currentTime }

    @Test fun theServersTimeIsKeptBetweenOneAndThirtySeconds() {
        assertEquals(1_000, RateLimits { 0 }.reportRateLimited("k", 0))
        assertEquals(1_000, RateLimits { 0 }.reportRateLimited("k", -5))
        assertEquals(12_000, RateLimits { 0 }.reportRateLimited("k", 12_000))
        assertEquals(30_000, RateLimits { 0 }.reportRateLimited("k", Long.MAX_VALUE))
    }

    @Test fun withoutATimeEachLimitDoublesTheWaitUpToAMinute() {
        val limits = RateLimits { 0 }
        assertEquals(listOf(1, 2, 4, 8, 16, 32, 60, 60), List(8) { (limits.reportRateLimited("k", null) / 1_000).toInt() })
        repeat(1_000) { assertEquals(60_000, limits.reportRateLimited("k", null)) }
    }

    @Test fun aServersTimeStartsTheDoublingAgain() = runTest {
        val limits = limits()
        repeat(4) { limits.reportRateLimited("k", null) }
        limits.awaitClear("k")
        limits.reportRateLimited("k", 1_000)
        limits.awaitClear("k")
        assertEquals(1_000, limits.reportRateLimited("k", null))
    }

    @Test fun waitingDoesNotForgetTheDoublingButASuccessDoes() = runTest {
        val limits = limits()
        limits.reportRateLimited("k", null)
        limits.awaitClear("k")
        assertEquals(1_000, currentTime)
        assertEquals(2_000, limits.reportRateLimited("k", null))
        limits.awaitClear("k")
        limits.reportSuccess("k")
        assertEquals(1_000, limits.reportRateLimited("k", null))
    }

    @Test fun aShortWaitNeverShortensALongerOne() = runTest {
        val limits = limits()
        limits.reportRateLimited("k", 30_000)
        assertEquals("the caller hears the real time", 30_000, limits.reportRateLimited("k", 1_000))
        assertEquals(30_000, limits.remainingMs("k"))
    }

    @Test fun aLateSuccessOfAnOlderRequestDoesNotEndTheCooldown() = runTest {
        val limits = limits()
        limits.reportRateLimited("k", 10_000)
        limits.reportSuccess("k")
        assertEquals(10_000, limits.remainingMs("k"))
    }

    @Test fun whoWaitsAlsoWaitsForALaterEnd() = runTest {
        val limits = limits()
        limits.reportRateLimited("k", 5_000)
        val waiting = async { limits.awaitClear("k"); currentTime }
        advanceTimeBy(4_000)
        limits.reportRateLimited("k", 20_000)
        assertEquals(24_000L, waiting.await())
    }

    @Test fun keysDoNotDisturbEachOtherAndUnknownOnesAreFree() = runTest {
        val limits = limits()
        limits.reportRateLimited("a", 9_000)
        limits.awaitClear("b")
        assertEquals(0, currentTime)
        assertEquals(0, limits.remainingMs("b"))
        advanceTimeBy(20_000)
        limits.awaitClear("a")
        assertEquals("an old cooldown does not delay", 20_000, currentTime)
    }

    @Test fun waitingCanBeCancelledAtOnce() = runTest {
        val limits = limits()
        limits.reportRateLimited("k", 30_000)
        var passed = false
        val waiting = launch { limits.awaitClear("k"); passed = true }
        runCurrent()
        waiting.cancelAndJoin()
        assertFalse(passed)
        assertEquals(0, currentTime)
    }

    @Test fun manyReportsAtOnceAreAllCounted() {
        val limits = RateLimits { 0 }
        val threads = Executors.newFixedThreadPool(8)
        repeat(1_000) { threads.execute { limits.reportRateLimited("k", null) } }
        threads.shutdown()
        assertTrue(threads.awaitTermination(10, TimeUnit.SECONDS))
        assertEquals(60_000, limits.remainingMs("k"))
    }
}
