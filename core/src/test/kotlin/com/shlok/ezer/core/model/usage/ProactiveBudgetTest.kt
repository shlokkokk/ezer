package com.shlok.ezer.core.model.usage

import com.shlok.ezer.core.model.ModelError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProactiveBudgetTest {
    @Test fun defaultIsAValidBudget() {
        assertEquals(200_000L, ProactiveBudget.DEFAULT_DAILY_LIMIT)
        assertTrue(TokenBudgetLimits.valid(ProactiveBudget.DEFAULT_DAILY_LIMIT))
    }

    @Test fun missingOrInvalidStoredLimitFallsBackToDefaultNeverUnlimited() {
        for (bad in listOf(null, 0L, -1L, TokenBudgetLimits.MIN - 1, TokenBudgetLimits.MAX + 1)) {
            assertEquals("$bad", ProactiveBudget.DEFAULT_DAILY_LIMIT, ProactiveBudget.limitOf(bad))
        }
        assertEquals(TokenBudgetLimits.MIN, ProactiveBudget.limitOf(TokenBudgetLimits.MIN))
        assertEquals(TokenBudgetLimits.MAX, ProactiveBudget.limitOf(TokenBudgetLimits.MAX))
    }

    @Test fun stopsOnceUsageReachesTheLimit() {
        assertTrue(ProactiveBudget.allowed(0, 20_000))
        assertTrue(ProactiveBudget.allowed(19_999, 20_000))
        assertFalse(ProactiveBudget.allowed(20_000, 20_000))
        assertFalse(ProactiveBudget.allowed(25_000, 20_000))
        ProactiveBudget.check(19_999, 20_000)
        try {
            ProactiveBudget.check(20_001, 20_000)
            fail("Should refuse once the limit is reached")
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            assertEquals(20_000L, e.limit)
            assertEquals(20_001L, e.used)
            assertFalse(e.byCalls)
        }
    }

    
    @Test fun stopsOnceTheDailyCallCountIsReachedEvenWithNoReportedTokens() {
        assertEquals(200L, ProactiveBudget.callLimit(20_000))
        ProactiveBudget.check(0, 20_000, callsToday = 199)
        try {
            ProactiveBudget.check(0, 20_000, callsToday = 200)
            fail("Should refuse once the request limit is reached")
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            assertTrue(e.byCalls)
            assertEquals(200L, e.limit)
            assertEquals(200L, e.used)
        }
    }

    @Test fun callLimitFollowsTheTokenLimitWithAFloor() {
        assertEquals("Lower bound", 200L, ProactiveBudget.callLimit(TokenBudgetLimits.MIN))
        assertEquals("Lower bound", 200L, ProactiveBudget.callLimit(50_000))
        assertEquals(200L, ProactiveBudget.callLimit(50_249))
        assertEquals("Proportional above the lower bound", 201L, ProactiveBudget.callLimit(50_250))
        assertEquals("Default is 200k", 800L, ProactiveBudget.callLimit(ProactiveBudget.DEFAULT_DAILY_LIMIT))
        assertEquals(8_000L, ProactiveBudget.callLimit(2_000_000))
        assertEquals(400_000L, ProactiveBudget.callLimit(TokenBudgetLimits.MAX))
        assertTrue(ProactiveBudget.callLimit(ProactiveBudget.DEFAULT_DAILY_LIMIT) * 500 > ProactiveBudget.DEFAULT_DAILY_LIMIT)
    }

    @Test fun checkUsesTheDerivedCallLimit() {
        ProactiveBudget.check(0, 200_000, callsToday = 799)
        try {
            ProactiveBudget.check(0, 200_000, callsToday = 800)
            fail("At 200k tokens the request limit is 800")
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            assertTrue(e.byCalls)
            assertEquals(800L, e.limit)
        }
    }

    @Test fun triageStopsAtItsShareOfEachLimitOthersUseTheWhole() {
        assertEquals(80L, ProactiveBudget.TRIAGE_SHARE_PERCENT)
        assertEquals(160_000L, ProactiveBudget.triageShare(200_000))
        assertEquals(640L, ProactiveBudget.triageShare(800))
        val limit = 200_000L
        assertEquals(null, ProactiveBudget.triageExhausted(159_999, 639, limit))
        assertEquals(ProactiveBudget.Limit.Tokens, ProactiveBudget.triageExhausted(160_000, 0, limit))
        assertEquals(ProactiveBudget.Limit.Calls, ProactiveBudget.triageExhausted(0, 640, limit))
        assertEquals(null, ProactiveBudget.exhausted(160_000, 640, limit))
        ProactiveBudget.check(160_000, limit, 640)
        assertEquals(ProactiveBudget.Limit.Tokens, ProactiveBudget.exhausted(200_000, 0, limit))
        assertEquals(ProactiveBudget.Limit.Calls, ProactiveBudget.exhausted(0, 800, limit))
    }
}
