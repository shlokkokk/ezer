package com.shlok.ezer.task

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRelockTest {
    @Test fun keepsObligationUntilSystemConfirmsLock() {
        val c = TaskRelock()
        c.unlocked(7)
        assertEquals(TaskRelock.Decision.WAIT, c.decide(runsRemain = true, locked = false, interactions = 7, canLock = true))
        assertEquals(TaskRelock.Decision.LOCK, c.decide(runsRemain = false, locked = false, interactions = 7, canLock = true))
        assertTrue(c.hasPending())
        assertEquals(TaskRelock.Decision.LOCK, c.decide(runsRemain = false, locked = false, interactions = 7, canLock = true))
        c.confirmed()
        assertFalse(c.hasPending())
        assertEquals(TaskRelock.Decision.NONE, c.decide(runsRemain = false, locked = false, interactions = 7, canLock = true))
    }

    @Test fun onlyLocksAfterAnIdleGracePeriod() {
        val c = TaskRelock()
        c.unlocked(3)
        assertEquals(TaskRelock.Decision.WAIT_IDLE, c.decide(runsRemain = false, locked = false, interactions = 4, canLock = true))
        assertFalse(c.acceptIdle(start = 4, current = 5))
        assertTrue(c.hasPending())
        assertTrue(c.acceptIdle(start = 5, current = 5))
        assertEquals(TaskRelock.Decision.LOCK, c.decide(runsRemain = false, locked = false, interactions = 5, canLock = true))
        assertEquals(TaskRelock.Decision.WAIT_IDLE, c.decide(runsRemain = false, locked = false, interactions = 6, canLock = true))
    }

    @Test fun unavailableLockPathWarnsWithoutDroppingObligation() {
        val c = TaskRelock()
        c.unlocked(5)
        assertEquals(TaskRelock.Decision.WARN, c.decide(runsRemain = false, locked = false, interactions = 5, canLock = false))
        assertTrue(c.hasPending())
        assertEquals(TaskRelock.Decision.NONE, c.decide(runsRemain = false, locked = true, interactions = 5, canLock = false))
        assertFalse(c.hasPending())
    }

    @Test fun nothingToRelockWithoutAnUnlock() {
        val c = TaskRelock()
        assertFalse(c.hasPending())
        assertEquals(TaskRelock.Decision.NONE, c.decide(runsRemain = false, locked = false, interactions = 0, canLock = true))
    }
}
