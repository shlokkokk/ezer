package com.shlok.ezer.core.engine.device.oldtests

import com.shlok.ezer.core.device.*
import com.shlok.ezer.core.device.access.*
import com.shlok.ezer.core.device.adb.*
import com.shlok.ezer.core.device.shell.*
import com.shlok.ezer.core.engine.device.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityRepairTest {
    private val stuck = A11yObservation(enabled = true, connected = false)
    private val on = A11yObservation(enabled = true, connected = true)
    private val off = A11yObservation(enabled = false, connected = false)

    
    private inner class Rig(
        initial: A11yObservation = stuck,
        helperStatus: BuiltinShellStatus = BuiltinShellStatus.Running,
        var consent: RecoveryConsent = RecoveryConsent(),
        var comesBack: Boolean = true,
        val connectAfterMs: Long = 500,
        val result: PermissionResult = PermissionResult.Done,
        var direct: Boolean = false,
        unlocked: Boolean = true,
    ) {
        val userUnlocked = MutableStateFlow(unlocked)
        val service = MutableStateFlow(initial)
        val helper = MutableStateFlow(helperStatus)
        val restarts = mutableListOf<Long>()
        lateinit var scope: TestScope

        val repair = AccessibilityRepairEngine(
            restart = { gap ->
                restarts += scope.currentTime
                if (comesBack && result == PermissionResult.Done) {
                    scope.launch { kotlinx.coroutines.delay(gap + connectAfterMs); service.value = on }
                }
                result
            },
            consent = { consent },
            direct = { direct },
            now = { scope.currentTime },
        )

        fun start(s: TestScope) {
            scope = s
            s.backgroundScope.launch { repair.watch(service, helper, userUnlocked) }
            s.runCurrent()
        }
    }

    @Test
    fun waitsForTheFirstUnlockThenRepairs() = runTest {
        val rig = Rig(unlocked = false).also { it.start(this) }
        advanceTimeBy(AccessibilityRepairEngine.WORST_CASE_MS * 2)
        assertEquals(emptyList<Long>(), rig.restarts)
        assertNull(rig.repair.last.value)
        assertEquals(RepairPhase.Idle, rig.repair.phase.value)
        val unlockedAt = currentTime
        rig.userUnlocked.value = true
        advanceTimeBy(10_000)
        assertEquals(listOf(unlockedAt + AccessibilityRepairEngine.GRACE_MS), rig.restarts)
        assertEquals(on, rig.service.value)
        assertEquals(true, rig.repair.last.value?.restarted)
    }

    @Test
    fun repairsStuckServiceWhileHelperRuns() = runTest {
        val rig = Rig().also { it.start(this) }
        advanceTimeBy(AccessibilityRepairEngine.GRACE_MS - 1)
        assertEquals(emptyList<Long>(), rig.restarts)
        advanceTimeBy(10_000)
        assertEquals(listOf(AccessibilityRepairEngine.GRACE_MS), rig.restarts)
        val last = rig.repair.last.value!!
        assertTrue(last.restarted)
        assertEquals(1, last.attempts)
    }

    @Test
    fun noRepairWhenItConnectsDuringGrace() = runTest {
        val rig = Rig().also { it.start(this) }
        advanceTimeBy(1_000)
        rig.service.value = on
        advanceTimeBy(60_000)
        assertEquals(emptyList<Long>(), rig.restarts)
        assertNull(rig.repair.last.value)
    }

    @Test
    fun turnsItBackOnWhenRemovedFromTheSystemList() = runTest {
        val rig = Rig(initial = off).also { it.start(this) }
        advanceTimeBy(60_000)
        assertEquals(1, rig.restarts.size)
        assertTrue(rig.repair.last.value!!.restarted)
    }

    @Test
    fun noRepairWhenDeclinedInEzer() = runTest {
        val rig = Rig(consent = RecoveryConsent(declined = setOf(RecoveryCapability.Accessibility))).also { it.start(this) }
        advanceTimeBy(60_000)
        assertEquals(emptyList<Long>(), rig.restarts)
    }

    @Test
    fun repairsWithoutHelperWhenAppCanWriteSettingsItself() = runTest {
        val rig = Rig(initial = off, helperStatus = BuiltinShellStatus.NotPaired, direct = true).also { it.start(this) }
        advanceTimeBy(60_000)
        assertEquals(1, rig.restarts.size)
        assertTrue(rig.repair.last.value!!.restarted)
    }

    @Test
    fun waitsForHelperThenRepairs() = runTest {
        val rig = Rig(helperStatus = BuiltinShellStatus.Connecting).also { it.start(this) }
        advanceTimeBy(60_000)
        assertEquals(emptyList<Long>(), rig.restarts)
        rig.helper.value = BuiltinShellStatus.Running
        advanceTimeBy(AccessibilityRepairEngine.GRACE_MS + 1)
        assertEquals(1, rig.restarts.size)
    }

    
    @Test
    fun givingUpKeepsTheSystemReason() = runTest {
        val rig = Rig(result = PermissionResult.Failed("settings put: SecurityException")).also { it.start(this) }
        advanceTimeBy(120_000)
        val last = rig.repair.last.value!!
        assertFalse(last.restarted)
        assertEquals("settings put: SecurityException", last.error)
    }

    @Test
    fun givesUpAfterLimitWithBackoff() = runTest {
        val rig = Rig(comesBack = false).also { it.start(this) }
        advanceTimeBy(120_000)
        assertEquals(AccessibilityRepairEngine.MAX_ATTEMPTS, rig.restarts.size)
        val gap = rig.restarts[1] - rig.restarts[0]
        assertTrue("gap $gap", gap >= AccessibilityRepairEngine.CONNECT_TIMEOUT_MS + AccessibilityRepairEngine.BACKOFF_MS)
        assertFalse(rig.repair.last.value!!.restarted)
        assertNull(rig.repair.last.value!!.error)
        rig.helper.value = BuiltinShellStatus.Connecting
        runCurrent()
        rig.helper.value = BuiltinShellStatus.Running
        advanceTimeBy(120_000)
        assertEquals(AccessibilityRepairEngine.MAX_ATTEMPTS, rig.restarts.size)
    }

    @Test
    fun newIncidentAfterItCameBackCountsAgain() = runTest {
        val rig = Rig(comesBack = false).also { it.start(this) }
        advanceTimeBy(120_000)
        assertEquals(2, rig.restarts.size)
        rig.service.value = on
        runCurrent()
        rig.comesBack = true
        rig.service.value = stuck
        advanceTimeBy(60_000)
        assertEquals(3, rig.restarts.size)
        assertTrue(rig.repair.last.value!!.restarted)
    }

    @Test
    fun failedCommandCountsAsAttempt() = runTest {
        val rig = Rig(result = PermissionResult.Failed("boom")).also { it.start(this) }
        advanceTimeBy(120_000)
        assertEquals(AccessibilityRepairEngine.MAX_ATTEMPTS, rig.restarts.size)
        assertFalse(rig.repair.last.value!!.restarted)
    }

    @Test
    fun stopsRetryingWhenDeclinedInEzerBetweenAttempts() = runTest {
        val rig = Rig(comesBack = false).also { it.start(this) }
        advanceTimeBy(AccessibilityRepairEngine.GRACE_MS + 1)
        assertEquals(1, rig.restarts.size)
        rig.consent = RecoveryConsent(declined = setOf(RecoveryCapability.Accessibility))
        advanceTimeBy(120_000)
        assertEquals(1, rig.restarts.size)
    }

    @Test
    fun slowConnectWithinTimeoutIsSuccess() = runTest {
        val rig = Rig(connectAfterMs = AccessibilityRepairEngine.CONNECT_TIMEOUT_MS - 2_000).also { it.start(this) }
        advanceTimeBy(60_000)
        assertEquals(1, rig.restarts.size)
        assertTrue(rig.repair.last.value!!.restarted)
    }

    @Test
    fun phaseFollowsTheRepair() = runTest {
        val rig = Rig(connectAfterMs = 2_000).also { it.start(this) }
        assertEquals(RepairPhase.Pending, rig.repair.phase.value)
        advanceTimeBy(AccessibilityRepairEngine.GRACE_MS + 1)
        assertEquals(RepairPhase.Repairing, rig.repair.phase.value)
        advanceTimeBy(10_000)
        assertEquals(RepairPhase.Idle, rig.repair.phase.value)
        assertEquals(RepairPhase.Pending, Rig(initial = off).also { it.start(this) }.repair.phase.value)
        val declined = RecoveryConsent(declined = setOf(RecoveryCapability.Accessibility))
        assertEquals(RepairPhase.Idle, Rig(initial = off, consent = declined).also { it.start(this) }.repair.phase.value)
    }

    @Test
    fun phaseIdleAfterGivingUp() = runTest {
        val rig = Rig(comesBack = false).also { it.start(this) }
        advanceTimeBy(AccessibilityRepairEngine.WORST_CASE_MS)
        assertEquals(RepairPhase.Idle, rig.repair.phase.value)
        assertEquals(AccessibilityRepairEngine.MAX_ATTEMPTS, rig.restarts.size)
    }

    @Test
    fun awaitKeepsTheShortWaitWhenNothingIsBeingRepaired() = runTest {
        val service = MutableStateFlow<String?>(null)
        val phase = MutableStateFlow(RepairPhase.Idle)
        val wait = async { AccessibilityRepairEngine.awaitService(service, phase, baseMs = 5_000) }
        advanceTimeBy(5_001)
        assertTrue(wait.isCompleted)
        assertNull(wait.await())
        assertEquals("svc", AccessibilityRepairEngine.awaitService(MutableStateFlow<String?>("svc"), phase, baseMs = 5_000))
    }

    @Test
    fun awaitWaitsThroughARepairThatSucceeds() = runTest {
        val service = MutableStateFlow<String?>(null)
        val phase = MutableStateFlow(RepairPhase.Repairing)
        val wait = async { AccessibilityRepairEngine.awaitService(service, phase, baseMs = 5_000) }
        advanceTimeBy(12_000)
        assertFalse(wait.isCompleted)
        service.value = "svc"
        phase.value = RepairPhase.Idle
        runCurrent()
        assertEquals("svc", wait.await())
    }

    @Test
    fun awaitStopsWhenTheRepairGivesUp() = runTest {
        val service = MutableStateFlow<String?>(null)
        val phase = MutableStateFlow(RepairPhase.Pending)
        val wait = async { AccessibilityRepairEngine.awaitService(service, phase, baseMs = 5_000) }
        advanceTimeBy(9_000)
        assertFalse(wait.isCompleted)
        phase.value = RepairPhase.Idle
        runCurrent()
        assertTrue(wait.isCompleted)
        assertNull(wait.await())
    }

    @Test
    fun awaitIsCapped() = runTest {
        val service = MutableStateFlow<String?>(null)
        val phase = MutableStateFlow(RepairPhase.Repairing)
        val wait = async { AccessibilityRepairEngine.awaitService(service, phase, baseMs = 5_000, capMs = 25_000) }
        advanceTimeBy(25_001)
        assertTrue(wait.isCompleted)
        assertNull(wait.await())
    }

    @Test
    fun awaitWithTheRealRepairEndToEnd() = runTest {
        val rig = Rig(connectAfterMs = 3_000).also { it.start(this) }
        val instance = MutableStateFlow<String?>(null)
        backgroundScope.launch { rig.service.collect { instance.value = if (it.connected) "svc" else null } }
        val wait = async { AccessibilityRepairEngine.awaitService(instance, rig.repair.phase, baseMs = 5_000) }
        advanceTimeBy(AccessibilityRepairEngine.WORST_CASE_MS)
        assertEquals("svc", wait.await())
    }
}
