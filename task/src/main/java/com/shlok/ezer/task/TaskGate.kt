package com.shlok.ezer.task

import com.shlok.ezer.task.R
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

class TaskGate(
    private val locked: StateFlow<Boolean>,
    private val shellAvailable: StateFlow<Boolean>,
    
    private val refreshLocked: (() -> Unit)? = null,
    
    private val unattendedUnlock: (suspend () -> String)? = null,
    
    private val unlockFailureMessage: (String) -> String = { tr(R.string.device_local_unlock_failed) },
    
    private val recoverUnlockFailure: () -> Boolean = { false },
    
    private val onRecoveryFailure: (String) -> Unit = {},
    
    private val resumeTimeoutMs: Long? = null,
    
    private val allowVirtualDisplayWhileLocked: () -> Boolean = { false },
    private val moveBack: suspend () -> Boolean,
) {
    private val movedAway = MutableStateFlow(false)
    private val userOnPage = MutableStateFlow(false)
    private val resumes = MutableStateFlow(0)
    
    private var hasPassed = false
    
    @Volatile private var resumesAtMove = 0

    fun onTaskMovedAway() {
        if (!movedAway.value) resumesAtMove = resumes.value
        movedAway.value = true
    }

    
    val movedAwayPending: Boolean get() = movedAway.value

    
    fun onUserOnPage() { userOnPage.value = true }

    
    val userOnPagePending: Boolean get() = userOnPage.value

    
    fun resume() {
        resumes.update { it + 1 }
        userOnPage.value = false
    }

    
    suspend fun pass(phone: () -> Boolean = { true }, setWaiting: (TaskState?) -> Unit): Boolean {
        var recoveredMidRun = false
        while (true) {
            refreshLocked?.invoke()
            val onPhone = phone()
            when {
                userOnPage.value -> {
                    setWaiting(TaskState.Held(paused(USER_ON_PAGE)))
                    userOnPage.first { !it }
                }
                onPhone && !shellAvailable.value -> {
                    if (!pauseUntilResume(SHELL_DOWN, setWaiting) && !shellAvailable.value) throw UnattendedPauseException(gaveUp(R.string.gate_shell_down_gave_up))
                }
                onPhone && movedAway.value -> {
                    if (!pauseUntilResume(MOVED_AWAY, setWaiting, seen = resumesAtMove)) throw UnattendedPauseException(gaveUp())
                    try {
                        while (shellAvailable.value && !moveBack()) {
                            if (!pauseUntilResume(MOVE_BACK_FAILED, setWaiting)) throw UnattendedPauseException(gaveUp())
                        }
                    } catch (e: TargetAppRestoreFailed) {
                        movedAway.value = false
                        setWaiting(null)
                        throw e
                    }
                    if (shellAvailable.value) movedAway.value = false
                }
                onPhone && locked.value && !allowVirtualDisplayWhileLocked() -> {
                    recoveredMidRun = recoveredMidRun || hasPassed
                    setWaiting(TaskState.Held(LOCKED))
                    if (unattendedUnlock == null) {
                        locked.first { !it }
                    } else {
                        val status = try { unattendedUnlock.invoke() }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { refreshLocked?.invoke(); "internal_error" }
                        if (locked.value) {
                            if (!hasPassed || !recoverUnlockFailure()) throw UnattendedLockException(unlockFailureMessage(status), status)
                            onRecoveryFailure(status)
                            locked.first { !it }
                        }
                    }
                }
                else -> {
                    hasPassed = true
                    setWaiting(null)
                    return recoveredMidRun
                }
            }
        }
    }

    
    suspend fun pauseForUser(why: String, setWaiting: (TaskState?) -> Unit) {
        val seen = resumes.value
        setWaiting(TaskState.Held(GateReason("paused", why, resumable = true, needsYou = true)))
        resumes.first { it != seen }
    }

    
    private suspend fun pauseUntilResume(why: String, setWaiting: (TaskState?) -> Unit, seen: Int = resumes.value): Boolean {
        setWaiting(TaskState.Held(paused(why)))
        suspend fun continued() = resumes.first { it != seen }
        val limit = resumeTimeoutMs ?: run { continued(); return true }
        return withTimeoutOrNull(limit) { continued() } != null
    }

    
    private fun gaveUp(text: Int = R.string.gate_moved_away_gave_up) = tr(text, ((resumeTimeoutMs ?: 0L) + 59_999) / 60_000)

    companion object {
        
        val LOCKED = GateReason("waiting_unlock")

        
        fun paused(why: String) = GateReason("paused", why, resumable = true)

        
        fun userStep(why: String) = GateReason("waiting_user", why, needsYou = true)

        
        fun pickCopy(app: String?) = app?.let { tr(R.string.gate_pick_app, it) } ?: tr(R.string.gate_pick_system)

        
        fun finishCopy(app: String?) = app?.let { tr(R.string.gate_finish_app, it) } ?: tr(R.string.gate_finish_unknown)

        val MOVED_AWAY: String get() = tr(R.string.gate_moved_away)
        val MOVE_BACK_FAILED: String get() = tr(R.string.gate_move_back_failed)
        val SHELL_DOWN: String get() = tr(R.string.gate_shell_down)
        
        val USER_ON_PAGE: String get() = tr(R.string.gate_user_on_page)

        
        const val UNATTENDED_RESUME_TIMEOUT_MS = 10 * 60_000L

        
        fun resumeTimeoutFor(attendance: Attendance): Long? =
            if (attendance == Attendance.Unattended) UNATTENDED_RESUME_TIMEOUT_MS else null
    }
}

internal class UnattendedPauseException(message: String) : Exception(message)

internal class UnattendedLockException(message: String, val status: String) : Exception("$message [$status]")
