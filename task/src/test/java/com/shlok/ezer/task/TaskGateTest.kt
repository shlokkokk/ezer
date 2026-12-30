package com.shlok.ezer.task

import org.junit.Rule
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.run.Attendance
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

@OptIn(ExperimentalCoroutinesApi::class)
class TaskGateTest {
    @get:Rule val texts = EnglishStrings()

    private val locked = MutableStateFlow(false)
    private val shellUp = MutableStateFlow(true)
    private var moveBackCalls = 0
    private var moveBackResult = true
    private val gate = TaskGate(locked, shellUp) { moveBackCalls++; moveBackResult }
    private val reported = mutableListOf<TaskState?>()

    @Test
    fun passesImmediatelyWhenNothingBlocks() = runTest {
        gate.pass { reported += it }
        assertEquals(listOf<TaskState?>(null), reported)
    }

    @Test
    fun nonInteractiveWaitsForUnlockThenResumesByItself() = runTest {
        locked.value = LockState.Reading(interactive = false, keyguardLocked = false, deviceLocked = false).locked
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        assertFalse(passed)
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())

        locked.value = LockState.Reading(interactive = true, keyguardLocked = true, deviceLocked = true).locked
        runCurrent()
        assertFalse(passed)
        locked.value = LockState.Reading(interactive = true, keyguardLocked = false, deviceLocked = false).locked
        runCurrent()
        assertTrue(passed)
        assertEquals(null, reported.last())
    }

    @Test
    fun gateRefreshesSystemLockStateBeforeAllowingWrite() = runTest {
        var systemLocked = true
        var unlocks = 0
        val refreshed = TaskGate(locked, shellUp,
            refreshLocked = { locked.value = systemLocked },
            unattendedUnlock = {
                unlocks++
                systemLocked = false
                locked.value = false
                "unlocked"
            }) { true }

        refreshed.pass { reported += it }

        assertEquals(1, unlocks)
        assertEquals(listOf<TaskState?>(TaskState.Held(TaskGate.LOCKED), null), reported)
    }

    @Test
    fun unattendedTaskUnlocksThenContinues() = runTest {
        locked.value = true
        var unlocks = 0
        val unattended = TaskGate(locked, shellUp, unattendedUnlock = {
            unlocks++
            locked.value = false
            "unlocked"
        }) { true }

        unattended.pass { reported += it }

        assertEquals(1, unlocks)
        assertEquals(listOf<TaskState?>(TaskState.Held(TaskGate.LOCKED), null), reported)
    }

    @Test
    fun unattendedTaskFailsWhenUnlockIsUnavailable() = runTest {
        locked.value = true
        val unattended = TaskGate(locked, shellUp, unattendedUnlock = { "unsupported_keyguard" }) { true }

        val result = withTimeoutOrNull(1_000) { runCatching { unattended.pass { reported += it } } }

        val error = result?.exceptionOrNull()
        assertTrue(error is UnattendedLockException)
        assertEquals("unsupported_keyguard", (error as UnattendedLockException).status)
        assertTrue(error.message.orEmpty().endsWith("[unsupported_keyguard]"))
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())
    }

    @Test
    fun virtualDisplayWhileLockedSkipsTheLockGate() = runTest {
        locked.value = true
        var unlocks = 0
        val gate = TaskGate(locked, shellUp,
            unattendedUnlock = { unlocks++; "unlocked" },
            allowVirtualDisplayWhileLocked = { true }) { true }

        gate.pass { reported += it }

        assertEquals(0, unlocks)
        assertEquals(listOf<TaskState?>(null), reported)
    }

    @Test
    fun channelUnlockFailureUsesItsOwnGuidanceAndDoesNotRetry() = runTest {
        locked.value = true
        var unlocks = 0
        val channel = TaskGate(locked, shellUp,
            unattendedUnlock = { unlocks++; "disabled" },
            unlockFailureMessage = { _ -> S.taskEngine.deviceLocalUnlockFailed }) { true }

        val result = withTimeoutOrNull(1_000) { runCatching { channel.pass { reported += it } } }

        val error = result?.exceptionOrNull()
        assertTrue(error is UnattendedLockException)
        assertEquals("${S.taskEngine.deviceLocalUnlockFailed} [disabled]", error?.message)
        assertEquals(1, unlocks)
        assertTrue(locked.value)
        assertEquals(listOf(TaskState.Held(TaskGate.LOCKED)), reported)
    }

    
    @Test
    fun midRunFailedUnlockWaitsForManualUnlockWithoutRetryingCredential() = runTest {
        var attempts = 0
        var failure: String? = null
        val recovering = TaskGate(locked, shellUp,
            unattendedUnlock = { attempts++; "attempt_blocked" },
            recoverUnlockFailure = { true },
            onRecoveryFailure = { failure = it }) { true }
        assertFalse(recovering.pass { reported += it })
        locked.value = true
        var resumed = false
        var needsFreshScreen: Boolean? = null
        launch { needsFreshScreen = recovering.pass { reported += it }; resumed = true }
        runCurrent()
        assertEquals(1, attempts)
        assertEquals("attempt_blocked", failure)
        assertFalse(resumed)
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())
        locked.value = false
        runCurrent()
        assertTrue(resumed)
        assertEquals(true, needsFreshScreen)
        assertEquals(1, attempts)
    }

    
    @Test
    fun midRunSuccessfulAutoUnlockAlsoRequiresFreshScreen() = runTest {
        val recovering = TaskGate(locked, shellUp,
            unattendedUnlock = { locked.value = false; "unlocked" },
            recoverUnlockFailure = { true }) { true }
        assertFalse(recovering.pass { reported += it })
        locked.value = true
        assertTrue(recovering.pass { reported += it })
        assertFalse(locked.value)
    }

    
    @Test
    fun midRunUnlockExceptionWaitsForUserInsteadOfLosingProgress() = runTest {
        var reportedStatus: String? = null
        val recovering = TaskGate(locked, shellUp,
            unattendedUnlock = { error("helper disconnected") }, recoverUnlockFailure = { true },
            onRecoveryFailure = { reportedStatus = it }) { true }
        assertFalse(recovering.pass { reported += it })
        locked.value = true
        var resumed = false
        launch { recovering.pass { reported += it }; resumed = true }
        runCurrent()
        assertEquals("internal_error", reportedStatus)
        assertFalse(resumed)
        locked.value = false
        runCurrent()
        assertTrue(resumed)
    }

    
    @Test
    fun initialFailureStillEndsUnattendedRun() = runTest {
        locked.value = true
        val recovering = TaskGate(locked, shellUp,
            unattendedUnlock = { "unsupported_keyguard" }, recoverUnlockFailure = { true }) { true }
        val outcome = runCatching { recovering.pass { reported += it } }
        assertTrue(outcome.exceptionOrNull() is UnattendedLockException)
    }

    
    @Test
    fun unauthorizedRunStillFailsWhenUnlockErrors() = runTest {
        locked.value = true
        val recovering = TaskGate(locked, shellUp,
            unattendedUnlock = { error("helper disconnected") }, recoverUnlockFailure = { false }) { true }
        val outcome = runCatching { recovering.pass { reported += it } }
        assertTrue(outcome.exceptionOrNull() is UnattendedLockException)
        assertEquals("internal_error", (outcome.exceptionOrNull() as UnattendedLockException).status)
    }

    
    @Test
    fun attendedRunResumedFromManualUnlockRequiresFreshScreen() = runTest {
        assertFalse(gate.pass { reported += it })
        locked.value = true
        var passed = false
        var needsFreshScreen: Boolean? = null
        launch { needsFreshScreen = gate.pass { reported += it }; passed = true }
        runCurrent()
        assertFalse(passed)
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())
        locked.value = false
        runCurrent()
        assertTrue(passed)
        assertEquals(true, needsFreshScreen)
    }

    @Test
    fun unattendedTaskTrustsRefreshedSystemStateOverAttemptOutcome() = runTest {
        locked.value = true
        val unattended = TaskGate(locked, shellUp, unattendedUnlock = {
            locked.value = false
            "disabled"
        }) { true }

        unattended.pass { reported += it }

        assertEquals(listOf<TaskState?>(TaskState.Held(TaskGate.LOCKED), null), reported)
    }

    @Test
    fun movedAwayPausesUntilUserContinuesThenMovesBack() = runTest {
        gate.resume()
        gate.onTaskMovedAway()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        assertFalse(passed)
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.MOVED_AWAY)), reported.last())
        assertEquals(0, moveBackCalls)

        gate.resume()
        runCurrent()
        assertTrue(passed)
        assertEquals(1, moveBackCalls)

        reported.clear()
        gate.pass { reported += it }
        assertEquals(listOf<TaskState?>(null), reported)
    }

    
    @Test
    fun userOnPagePausesAnyStepUntilContinue() = runTest {
        gate.onUserOnPage()
        assertTrue(gate.userOnPagePending)
        var passed = false
        launch { gate.pass({ false }) { reported += it }; passed = true }
        runCurrent()
        assertFalse(passed)
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.USER_ON_PAGE)), reported.last())
        gate.resume()
        runCurrent()
        assertTrue(passed)
        assertFalse(gate.userOnPagePending)
        assertEquals(0, moveBackCalls)
        gate.onUserOnPage()
        gate.resume()
        reported.clear()
        gate.pass { reported += it }
        assertEquals(listOf<TaskState?>(null), reported)
    }

    @Test
    fun failedMoveBackStaysPaused() = runTest {
        moveBackResult = false
        gate.onTaskMovedAway()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        gate.resume()
        runCurrent()
        assertFalse(passed)
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.MOVE_BACK_FAILED)), reported.last())

        moveBackResult = true
        gate.resume()
        runCurrent()
        assertTrue(passed)
    }

    @Test
    fun helperLossPausesUntilBackAndUserContinues() = runTest {
        shellUp.value = false
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.SHELL_DOWN)), reported.last())

        gate.resume()
        runCurrent()
        assertFalse(passed)

        shellUp.value = true
        runCurrent()
        assertFalse(passed)
        gate.resume()
        runCurrent()
        assertTrue(passed)
    }

    
    @Test
    fun unattendedMovedAwayGivesUpAtTheBoundWhenNobodyContinues() = runTest {
        var moveBacks = 0
        val unattended = TaskGate(locked, shellUp, resumeTimeoutMs = 60_000L) { moveBacks++; true }
        unattended.onTaskMovedAway()
        val outcome = withTimeoutOrNull(61_000) { runCatching { unattended.pass { reported += it } } }
        assertEquals(60_000L, testScheduler.currentTime)
        val error = outcome?.exceptionOrNull()
        assertTrue("should throw when due UnattendedPauseException,actual: $error", error is UnattendedPauseException)
        assertEquals(S.taskEngine.gateMovedAwayGaveUp(minutes = 1), error?.message)
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.MOVED_AWAY)), reported.last())
        assertEquals(0, moveBacks)
    }

    @Test
    fun unattendedMovedAwayResumesWhenUserContinuesInTime() = runTest {
        var moveBacks = 0
        val unattended = TaskGate(locked, shellUp, resumeTimeoutMs = 60_000L) { moveBacks++; true }
        unattended.onTaskMovedAway()
        var passed = false
        launch { unattended.pass { reported += it }; passed = true }
        runCurrent()
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.MOVED_AWAY)), reported.last())
        advanceTimeBy(59_999)
        runCurrent()
        assertFalse("one millisecond short should not finish", passed)
        unattended.resume()
        runCurrent()
        assertTrue(passed)
        assertEquals(1, moveBacks)
        assertEquals(null, reported.last())
    }

    
    @Test
    fun attendedMovedAwayKeepsWaitingPastTheUnattendedBound() = runTest {
        gate.onTaskMovedAway()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        advanceTimeBy(TaskGate.UNATTENDED_RESUME_TIMEOUT_MS * 3)
        runCurrent()
        assertFalse(passed)
        gate.resume()
        runCurrent()
        assertTrue(passed)
        assertEquals(1, moveBackCalls)
    }

    
    @Test
    fun unattendedFailedMoveBackAlsoGivesUpAtTheBound() = runTest {
        val unattended = TaskGate(locked, shellUp, resumeTimeoutMs = 60_000L) { false }
        unattended.onTaskMovedAway()
        unattended.resume()
        val outcome = withTimeoutOrNull(61_000) { runCatching { unattended.pass { reported += it } } }
        assertEquals(60_000L, testScheduler.currentTime)
        assertTrue(outcome?.exceptionOrNull() is UnattendedPauseException)
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.MOVE_BACK_FAILED)), reported.last())
    }

    @Test
    fun unattendedWithoutTheHelperGivesUpAtTheBoundUnlessItIsBack() = runTest {
        shellUp.value = false
        val unattended = TaskGate(locked, shellUp, resumeTimeoutMs = 60_000L) { true }
        val outcome = withTimeoutOrNull(61_000) { runCatching { unattended.pass { reported += it } } }
        assertEquals(60_000L, testScheduler.currentTime)
        assertEquals(S.taskEngine.gateShellDownGaveUp(minutes = 1), (outcome?.exceptionOrNull() as? UnattendedPauseException)?.message)

        var passed = false
        launch { unattended.pass { reported += it }; passed = true }
        advanceTimeBy(30_000)
        shellUp.value = true
        advanceTimeBy(30_001)
        assertTrue("the helper is back and nobody is there to continue", passed)
    }

    @Test
    fun resumeTimeoutOnlyForUnattendedRuns() {
        assertEquals(TaskGate.UNATTENDED_RESUME_TIMEOUT_MS, TaskGate.resumeTimeoutFor(Attendance.Unattended))
        assertNull(TaskGate.resumeTimeoutFor(Attendance.Present))
        assertNull(TaskGate.resumeTimeoutFor(Attendance.Reachable))
        assertEquals(10, TaskGate.UNATTENDED_RESUME_TIMEOUT_MS / 60_000)
    }

    @Test
    fun movedAwayMeansOnMainAndNotOnAgentDisplay() {
        assertTrue(DeviceStateWatcher.isMovedAway(agentTop = 5, mainTop = 7, taskId = 7))
        assertFalse(DeviceStateWatcher.isMovedAway(agentTop = 7, mainTop = 3, taskId = 7))
        assertFalse(DeviceStateWatcher.isMovedAway(agentTop = -1, mainTop = 3, taskId = 7))
        assertFalse(DeviceStateWatcher.isMovedAway(agentTop = -1, mainTop = -1, taskId = -1))
    }

    @Test
    fun continueTappedRightAsPauseIsShownIsNotLost() = runTest {
        gate.onTaskMovedAway()
        var passed = false
        launch {
            gate.pass { reported += it; if (it is TaskState.Held && moveBackCalls == 0) gate.resume() }
            passed = true
        }
        runCurrent()
        assertTrue(passed)
        assertEquals(1, moveBackCalls)
    }

    @Test
    fun exposesPendingMoveForImmediateNotice() {
        assertFalse(gate.movedAwayPending)
        gate.onTaskMovedAway()
        assertTrue(gate.movedAwayPending)
    }

    @Test
    fun continueTappedAfterMoveDetectedButBeforeGateCounts() = runTest {
        gate.onTaskMovedAway()
        gate.resume()
        gate.pass { reported += it }
        assertEquals(1, moveBackCalls)
        assertEquals(null, reported.last())
    }

    /** Web/sandbox steps do not need the shell, virtual display move-back, or phone screen unlock. */
    @Test
    fun shellMovedAwayAndLockedOnlyCheckedForPhoneSteps() = runTest {
        shellUp.value = false
        gate.onTaskMovedAway()
        locked.value = true
        gate.pass({ false }) { reported += it }
        assertEquals(listOf<TaskState?>(null), reported)

        var passed = false
        launch { gate.pass({ true }) { reported += it }; passed = true }
        runCurrent()
        assertFalse(passed)
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.SHELL_DOWN)), reported.last())
        coroutineContext.cancelChildren()
    }

    
    @Test
    fun lockedScreenBlocksOnlyPhoneStepsAndOnlyThoseTryToUnlock() = runTest {
        var unlocks = 0
        val unattended = TaskGate(locked, shellUp, unattendedUnlock = { unlocks++; "credential_required" }) { true }
        locked.value = true
        assertFalse(unattended.pass({ false }) { reported += it })
        assertEquals(0, unlocks)
        assertEquals(listOf<TaskState?>(null), reported)
        val failure = runCatching { unattended.pass({ true }) { reported += it } }.exceptionOrNull()
        assertEquals(1, unlocks)
        assertTrue(failure is UnattendedLockException)
        assertEquals("credential_required", (failure as UnattendedLockException).status)
    }

    @Test
    fun aPauseInTheSettingsHoldsTheNextStepUntilItEnds() = runTest {
        val off = MutableStateFlow(true)
        val gate = TaskGate(locked, shellUp, switchedOff = off) { true }
        var passed = false
        val waiting = launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        gate.resume()
        runCurrent()
        assertFalse(passed)
        assertEquals(TaskState.Held(TaskGate.SWITCHED_OFF), reported.last())
        off.value = false
        runCurrent()
        assertTrue(passed)
        assertNull(reported.last())
        waiting.join()
    }

    @Test
    fun aPauseInTheSettingsLeavesWebStepsAlone() = runTest {
        TaskGate(locked, shellUp, switchedOff = MutableStateFlow(true)) { true }.pass(phone = { false }) { reported += it }
        assertEquals(listOf<TaskState?>(null), reported)
    }

    @Test
    fun aTaskNobodyWatchesGivesUpOnALongPause() = runTest {
        val gate = TaskGate(locked, shellUp, resumeTimeoutMs = 60_000L, switchedOff = MutableStateFlow(true)) { true }
        val end = runCatching { gate.pass { reported += it } }.exceptionOrNull()
        assertEquals(S.taskEngine.phoneControlPaused, end?.message)
    }
}
