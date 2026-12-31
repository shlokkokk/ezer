package com.shlok.ezer.task

import com.shlok.ezer.core.engine.device.PhoneAccessEngine
import android.app.Notification
import android.app.NotificationManager
import com.shlok.ezer.design.R as DesignR
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import com.shlok.ezer.task.TaskService.Companion.ensureChannels
import com.shlok.ezer.task.TaskService.Companion.openApp
import com.shlok.ezer.task.TaskService.Companion.nextResultId
import com.shlok.ezer.task.TaskService.Companion.CHANNEL_ATTENTION
import com.shlok.ezer.task.TaskService.Companion.ID_RELOCK
import com.shlok.ezer.task.TaskService.Companion.RELOCK_IDLE_GRACE_MS
import com.shlok.ezer.task.TaskService.Companion.RELOCK_POLL_TRIES
import com.shlok.ezer.task.TaskService.Companion.RELOCK_POLL_MS
import com.shlok.ezer.task.TaskService.Companion.cancel
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

internal fun TaskService.noteTaskUnlock() = taskRelock.unlocked(
    com.shlok.ezer.cap.phone.a11y.ScreenAccessibility.mainInteractionCount())

internal suspend fun TaskService.finishTaskRelock(ignore: TaskRun? = null) = relockMutex.withLock {
    val keyguard = getSystemService(android.app.KeyguardManager::class.java)
    fun count() = com.shlok.ezer.cap.phone.a11y.ScreenAccessibility.mainInteractionCount()
    fun runsRemain() = center.phoneUsers(ignore).isNotEmpty()
    fun accessibility() = com.shlok.ezer.cap.phone.a11y.ScreenAccessibility.instance.value
    fun decision() = taskRelock.decide(
        runsRemain = runsRemain(), locked = systemLockConfirmed(keyguard), interactions = count(),
        canLock = accessibility() != null && keeper.page.value == null,
    )
    var result = decision()
    if (result == TaskRelock.Decision.WAIT_IDLE) {
        val before = count()
        delay(RELOCK_IDLE_GRACE_MS)
        if (!taskRelock.acceptIdle(before, count())) { notifyRelockFailed(); return@withLock }
        result = decision()
    }
    when (result) {
        TaskRelock.Decision.NONE -> { clearUnlockGuardIfSafe(); return@withLock }
        TaskRelock.Decision.WAIT -> return@withLock
        TaskRelock.Decision.WARN, TaskRelock.Decision.WAIT_IDLE -> { notifyRelockFailed(); return@withLock }
        TaskRelock.Decision.LOCK -> Unit
    }
    repeat(2) {
        when (decision()) {
            TaskRelock.Decision.NONE -> { clearUnlockGuardIfSafe(); return@withLock }
            TaskRelock.Decision.WAIT -> return@withLock
            TaskRelock.Decision.WARN, TaskRelock.Decision.WAIT_IDLE -> { notifyRelockFailed(); return@withLock }
            TaskRelock.Decision.LOCK -> Unit
        }
        val accepted = accessibility()?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) == true
        if (accepted) repeat(RELOCK_POLL_TRIES) {
            if (systemLockConfirmed(keyguard)) {
                taskRelock.confirmed()
                clearUnlockGuardIfSafe()
                return@withLock
            }
            delay(RELOCK_POLL_MS)
        }
    }
    notifyRelockFailed()
}

internal fun TaskService.systemLockConfirmed(keyguard: android.app.KeyguardManager): Boolean =
    keyguard.isKeyguardLocked && (!keyguard.isKeyguardSecure || keyguard.isDeviceLocked)

internal fun TaskService.startUnlockGuard(): Boolean {
    ensureChannels(this)
    val manager = getSystemService(NotificationManager::class.java)
    val channel = manager.getNotificationChannel(CHANNEL_ATTENTION) ?: return false
    if (!manager.areNotificationsEnabled() || channel.importance == NotificationManager.IMPORTANCE_NONE) return false
    return runCatching {
        manager.notify(ID_RELOCK, Notification.Builder(this, CHANNEL_ATTENTION).setSmallIcon(DesignR.drawable.ic_notification)
            .setContentTitle(S.taskEngine.relockGuardTitle)
            .setContentText(S.taskEngine.relockGuardBody)
            .setStyle(Notification.BigTextStyle().bigText(S.taskEngine.relockGuardBody))
            .setContentIntent(openApp()).setOngoing(true).build())
        true
    }.getOrDefault(false)
}

internal fun TaskService.clearUnlockGuardIfSafe() {
    if (!taskRelock.hasPending()) runCatching { getSystemService(NotificationManager::class.java).cancel(ID_RELOCK) }
}

internal fun TaskService.notifyRelockFailed() {
    ensureChannels(this)
    runCatching {
        getSystemService(NotificationManager::class.java).notify(ID_RELOCK,
            Notification.Builder(this, CHANNEL_ATTENTION).setSmallIcon(DesignR.drawable.ic_notification)
                .setContentTitle(S.taskEngine.relockFailedTitle)
                .setContentText(S.taskEngine.relockFailedBody)
                .setStyle(Notification.BigTextStyle().bigText(S.taskEngine.relockFailedBody))
                .setContentIntent(openApp()).setOngoing(true).build())
    }
}

internal fun TaskService.notifyUnlockRecoveryNeeded(conversationId: String, status: String) {
    ensureChannels(this)
    val safeStatus = status.takeIf { it.matches(Regex("[a-z_]{1,50}")) }.orEmpty()
    val message = if (safeStatus == PhoneAccessEngine.KEYS_REFUSED) unlockKeysRefusedMessage()
        else S.taskEngine.unlockRecoveryBody + if (safeStatus.isBlank()) "" else " ($safeStatus)"
    runCatching {
        getSystemService(NotificationManager::class.java).notify(nextResultId(),
            Notification.Builder(this, CHANNEL_ATTENTION).setSmallIcon(DesignR.drawable.ic_notification)
                .setContentTitle(S.taskEngine.unlockRecoveryTitle).setContentText(message)
                .setStyle(Notification.BigTextStyle().bigText(message))
                .setContentIntent(openApp(conversationId)).setAutoCancel(true).build())
    }
}

internal fun unlockKeysRefusedMessage(): String =
    S.taskEngine.deviceUnlockKeysRefused(hint = com.shlok.ezer.cap.phone.setup.ShellGrantHints.hintFor())
