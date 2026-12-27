package com.shlok.ezer.proactive

import com.shlok.ezer.proactive.ProactiveLockPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveLockPolicyTest {
    private fun ProactiveLockPolicy.startOk(locked: Boolean, connected: Boolean) = start(locked, connected).also { if (Action.CatchUp in it) caughtUp() }
    private fun ProactiveLockPolicy.unlockedOk(connected: Boolean) = unlocked(connected).also { if (Action.CatchUp in it) caughtUp() }
    private fun ProactiveLockPolicy.connectedOk(locked: Boolean, nowMs: Long) = connected(locked, nowMs).also { if (Action.CatchUp in it) caughtUp() }

    @Test fun startUnlockedRebinds() = assertEquals(listOf(Action.Rebind), ProactiveLockPolicy(0).start(locked = false, connected = false))

    @Test fun startLockedKeepsTheStoredLockTime() {
        val p = ProactiveLockPolicy(100)
        assertEquals(emptyList<Action>(), p.startOk(locked = true, connected = false))
        assertEquals(100L, p.lockedAtMs)
        assertEquals(emptyList<Action>(), p.locked(500, connected = false))
        assertEquals(100L, p.lockedAtMs)
        assertEquals(listOf(Action.Rebind), p.unlockedOk(connected = false))
    }

    @Test fun lockPersistsOnceAndUnbinds() {
        val p = ProactiveLockPolicy(0)
        p.startOk(locked = false, connected = true)
        assertEquals(listOf(Action.PersistLockedAt(1_000), Action.Unbind), p.locked(1_000, connected = true))
        assertEquals(listOf(Action.Unbind), p.locked(2_000, connected = true))
        assertEquals(emptyList<Action>(), p.locked(3_000, connected = false))
        assertEquals(1_000L, p.lockedAtMs)
    }

    @Test fun unlockRebindsOrCatchesUpWhenStillConnected() {
        val p = ProactiveLockPolicy(0)
        p.startOk(locked = false, connected = true)
        p.locked(1_000, connected = true)
        assertEquals(listOf(Action.Rebind), p.unlockedOk(connected = false))
        assertEquals(emptyList<Action>(), p.unlockedOk(connected = false))
        p.locked(2_000, connected = true)
        assertEquals(listOf(Action.CatchUp), p.unlockedOk(connected = true))
    }

    @Test fun connectedWhileUnlockedCatchesUpAndWhileLockedUnbinds() {
        val p = ProactiveLockPolicy(0)
        p.startOk(locked = false, connected = false)
        assertEquals(listOf(Action.CatchUp), p.connectedOk(locked = false, nowMs = 10))
        assertEquals(listOf(Action.PersistLockedAt(20), Action.Unbind), p.connectedOk(locked = true, nowMs = 20))
    }

    @Test fun postIgnoredBeforeTheLockBroadcastMovesTheLockTimeBack() {
        val p = ProactiveLockPolicy(0)
        p.startOk(locked = false, connected = true)
        assertEquals(listOf(Action.PersistLockedAt(899), Action.Unbind), p.ignoredWhileLocked(900, connected = true))
        assertEquals(emptyList<Action>(), p.locked(1_000, connected = false))
        assertEquals(899L, p.lockedAtMs)
        assertEquals(listOf(Action.PersistLockedAt(799)), p.ignoredWhileLocked(800, connected = false))
        assertEquals(emptyList<Action>(), p.ignoredWhileLocked(950, connected = false))
        assertEquals(799L, p.lockedAtMs)
    }

    @Test fun relockBeforeTheListenerConnectsKeepsTheEarlierLockTime() {
        val p = ProactiveLockPolicy(0)
        assertEquals(listOf(Action.CatchUp), p.startOk(locked = false, connected = true))
        assertEquals(listOf(Action.PersistLockedAt(1_000), Action.Unbind), p.locked(1_000, connected = true))
        val postedN = 2_000L
        assertEquals(listOf(Action.Rebind), p.unlockedOk(connected = false))
        assertEquals(emptyList<Action>(), p.locked(3_000, connected = false))
        assertEquals(listOf(Action.Unbind), p.connectedOk(locked = true, nowMs = 3_500))
        assertEquals(1_000L, p.lockedAtMs)
        assertEquals(listOf(Action.Rebind), p.unlockedOk(connected = false))
        assertEquals(listOf(Action.CatchUp), p.connectedOk(locked = false, nowMs = 4_000))
        assertTrue("catch-up from N counted from before", p.lockedAtMs < postedN)
        assertEquals(listOf(Action.PersistLockedAt(5_000), Action.Unbind), p.locked(5_000, connected = true))
        assertEquals(5_000L, p.lockedAtMs)
    }

    @Test fun lockBeforeTheFirstConnectAfterStartKeepsTheStoredLockTime() {
        val p = ProactiveLockPolicy(100)
        assertEquals(listOf(Action.Rebind), p.startOk(locked = false, connected = false))
        assertEquals(emptyList<Action>(), p.locked(500, connected = false))
        assertEquals(100L, p.lockedAtMs)
        assertEquals(listOf(Action.Rebind), p.unlockedOk(connected = false))
        assertEquals(listOf(Action.CatchUp), p.connectedOk(locked = false, nowMs = 600))
        assertEquals(100L, p.lockedAtMs)
        assertEquals(listOf(Action.PersistLockedAt(900)), p.locked(900, connected = false))
    }

    @Test fun severalFlapsBeforeAConnectKeepTheFirstLockTime() {
        val p = ProactiveLockPolicy(0)
        p.startOk(locked = false, connected = true)
        p.locked(1_000, connected = true)
        for (t in listOf(2_000L, 3_000L, 4_000L)) {
            assertEquals(listOf(Action.Rebind), p.unlockedOk(connected = false))
            assertEquals(emptyList<Action>(), p.locked(t, connected = false))
        }
        assertEquals(listOf(Action.Unbind), p.connectedOk(locked = true, nowMs = 4_500))
        p.unlockedOk(connected = false)
        assertEquals(listOf(Action.CatchUp), p.connectedOk(locked = false, nowMs = 5_000))
        assertEquals(1_000L, p.lockedAtMs)
    }

    @Test fun eachLockAfterACatchUpPersistsItsOwnTime() {
        val p = ProactiveLockPolicy(0)
        p.startOk(locked = false, connected = true)
        for (t in listOf(1_000L, 2_000L, 3_000L)) {
            assertEquals(listOf(Action.PersistLockedAt(t), Action.Unbind), p.locked(t, connected = true))
            assertEquals(listOf(Action.Rebind), p.unlockedOk(connected = false))
            assertEquals(listOf(Action.CatchUp), p.connectedOk(locked = false, nowMs = t + 100))
            assertEquals(t, p.lockedAtMs)
        }
        p.locked(4_000, connected = true)
        assertEquals(listOf(Action.CatchUp), p.unlockedOk(connected = true))
        assertEquals(listOf(Action.PersistLockedAt(5_000)), p.locked(5_000, connected = false))
    }

    @Test fun ignoredWhileOwedOnlyMovesTheTimeEarlier() {
        val p = ProactiveLockPolicy(1_000)
        p.startOk(locked = false, connected = false)
        assertEquals(emptyList<Action>(), p.ignoredWhileLocked(1_500, connected = false))
        assertEquals(1_000L, p.lockedAtMs)
        assertEquals(listOf(Action.PersistLockedAt(799)), p.ignoredWhileLocked(800, connected = false))
        assertEquals(799L, p.lockedAtMs)
        p.unlockedOk(connected = false)
        assertEquals(listOf(Action.Unbind), p.ignoredWhileLocked(900, connected = true))
        assertEquals(799L, p.lockedAtMs)
    }

    @Test fun aCatchUpThatCouldNotReadTheShadeIsStillOwed() {
        val p = ProactiveLockPolicy(100_000)
        p.start(locked = true, connected = false)
        assertEquals(listOf(Action.Rebind), p.unlocked(connected = false))
        assertEquals(listOf(Action.CatchUp), p.connected(locked = false, nowMs = 160_000))
        assertTrue(p.catchUpOwed)
        assertEquals(listOf(Action.Unbind), p.locked(nowMs = 200_000, connected = true))
        assertEquals(100_000L, p.lockedAtMs)
        p.unlocked(connected = false)
        assertEquals(listOf(Action.CatchUp), p.connected(locked = false, nowMs = 260_000))
        val earlier = com.shlok.ezer.core.engine.proactive.NoticeRecord("k", "com.chat", 150_000, "t", "x")
        assertEquals(listOf(earlier), com.shlok.ezer.core.engine.proactive.CatchUp.select(listOf(earlier), enabledAtMs = 0, lastLockedAtMs = p.lockedAtMs - 5_000))
        p.caughtUp()
        assertEquals(false, p.catchUpOwed)
        assertEquals(listOf(Action.PersistLockedAt(300_000), Action.Unbind), p.locked(nowMs = 300_000, connected = true))
    }

    @Test fun anOwedCatchUpIsRetriedWhenPossible() {
        val p = ProactiveLockPolicy(0)
        p.start(locked = false, connected = true)
        assertTrue(p.catchUpOwed)
        assertEquals(listOf(Action.CatchUp), p.retry(locked = false, connected = true))
        assertEquals(emptyList<Action>(), p.retry(locked = true, connected = true))
        assertEquals(emptyList<Action>(), p.retry(locked = false, connected = false))
        p.caughtUp()
        assertEquals(emptyList<Action>(), p.retry(locked = false, connected = true))
        p.locked(1_000, connected = true)
        assertEquals(emptyList<Action>(), p.retry(locked = false, connected = true))
    }
}
