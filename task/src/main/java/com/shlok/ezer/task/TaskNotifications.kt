package com.shlok.ezer.task

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.platform.AppLabels
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.count
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.DeliveryState
import com.shlok.ezer.takeover.Takeover
import com.shlok.ezer.takeover.TakeoverActivity
import com.shlok.ezer.i18n.TaskUiCopy
import com.shlok.ezer.i18n.TaskStatusCopy
import kotlinx.coroutines.cancel
import com.shlok.ezer.task.TaskService.Companion.openApp
import com.shlok.ezer.task.TaskService.Companion.INPUT_TIMEOUT_MINUTES
import com.shlok.ezer.task.TaskService.Companion.ACTION_CANCEL
import com.shlok.ezer.task.TaskService.Companion.ACTION_RESUME
import com.shlok.ezer.task.TaskService.Companion.ACTION_TAKE_OVER
import com.shlok.ezer.task.TaskService.Companion.ACTION_HAND_BACK
import com.shlok.ezer.task.TaskService.Companion.ACTION_FINISHED_MYSELF
import com.shlok.ezer.task.TaskService.Companion.ACTION_SKIP
import com.shlok.ezer.task.TaskService.Companion.EXTRA_WAIT_KEY
import com.shlok.ezer.task.TaskService.Companion.ACTION_ANSWER
import com.shlok.ezer.task.TaskService.Companion.ACTION_APPROVE
import com.shlok.ezer.task.TaskService.Companion.ACTION_APPROVE_TASK
import com.shlok.ezer.task.TaskService.Companion.ACTION_DECLINE
import com.shlok.ezer.task.TaskService.Companion.FAILURE_STREAK_NOTICE
import com.shlok.ezer.task.TaskService.Companion.EXTRA_ANSWER
import com.shlok.ezer.task.TaskService.Companion.EXTRA_RUN
import com.shlok.ezer.task.TaskService.Companion.KEY_REPLY
import com.shlok.ezer.task.TaskService.Companion.CHANNEL_ATTENTION
import com.shlok.ezer.task.TaskService.Companion.CHANNEL_PROGRESS
import com.shlok.ezer.task.TaskService.Companion.ID_PROGRESS
import com.shlok.ezer.task.TaskService.Companion.SLOT_STRIDE
import com.shlok.ezer.task.TaskService.Companion.TAKEOVER_QUEUED
import com.shlok.ezer.task.TaskService.Companion.TAG
import com.shlok.ezer.task.TaskService.Companion.PREPARING
import com.shlok.ezer.task.TaskService.Companion.cancel
import com.shlok.ezer.task.TaskService.Companion.send
import com.shlok.ezer.task.TaskService.Companion.resultDelivery
import com.shlok.ezer.task.TaskService.Companion.describe
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.taskEngine

internal fun TaskService.awaitingUser(run: TaskRun, state: TaskState) =
    state !is TaskState.WaitingTakeover || run.takeoverStage.value != Takeover.Stage.None

/** True when the task stands still until the user does something. */
private val TaskState.needsUser get() = this is TaskState.WaitingTakeover || this is TaskState.WaitingInput || this is TaskState.WaitingConfirmation

internal fun TaskService.takeoverFirst(run: TaskRun) = run.takeover?.let(takeoverQueue::isFirst) ?: true

internal fun TaskService.startInForeground(run: TaskRun?, n: Notification) {
    val nid = run?.let { id(ID_PROGRESS, it) } ?: ID_PROGRESS
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        startForeground(nid, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    } else {
        startForeground(nid, n)
    }
}

internal fun TaskService.progressNotification(run: TaskRun, state: TaskState): Notification {
    val stage = run.chipStages.current
    val chip = if (Build.VERSION.SDK_INT >= 36) taskChip(run.provenance.origin, state, stage) else null
    val text = if (chip != null && state is TaskState.Running) chipDetail(state, stage)
        else describe(state) { AppLabels.label(this, it) }.second
    val warning = run.muteFailedFor?.let { "\n" + S.taskEngine.mayMakeSound }.orEmpty() +
        (if (state is TaskState.WaitingTakeover && !takeoverFirst(run)) "\n$TAKEOVER_QUEUED" else "")
    val count = (state as? TaskState.Running)?.let { it.progress?.count ?: stage?.count }
    val stop = action(run, S.taskEngine.chatStop, ACTION_CANCEL, 2)
    val b = Notification.Builder(this, CHANNEL_PROGRESS)
        .setSmallIcon(DesignR.drawable.ic_notification)
        .setContentTitle(S.taskEngine.notifTitle(task = TaskUiCopy.plainGoal(run.shownGoal)))
        .setContentText(text + warning)
        .setStyle(Notification.BigTextStyle().bigText(text + warning))
        .showCount(count, longText = warning.isNotEmpty())
        .privateWhenLocked(
            this, CHANNEL_PROGRESS, if (awaitingUser(run, state) && state.needsUser) S.taskEngine.lockedNeedsYou else S.taskEngine.lockedWorking,
            count, listOf(stop),
        )
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(openApp(state.jumpTarget(run.conversationId)))
    if (Build.VERSION.SDK_INT >= 36 && chip != null) {
        b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        b.setShortCriticalText(chip)
        // The public EXTRA_REQUEST_PROMOTED_ONGOING constant is exposed by SDK 36.1.
        b.extras.putBoolean("android.requestPromotedOngoing", true)
    }
    val active = center.running().size
    if (active >= 2) b.setSubText(S.taskEngine.active(active = active))
    when (state) {
        is TaskState.WaitingTakeover ->
            if (awaitingUser(run, state) && takeoverFirst(run)) takeoverActions(run).forEach(b::addAction)
            else b.addAction(stop)
        is TaskState.WaitingInput -> {
            b.addAction(replyAction(run, state.options))
            b.addAction(stop)
        }
        else -> {
            if (state is TaskState.Held && state.reason.resumable) b.addAction(action(run, S.taskEngine.chatContinue, ACTION_RESUME, 1))
            b.addAction(stop)
        }
    }
    return b.build()
}

internal fun TaskService.preparingNotification(): Notification = Notification.Builder(this, CHANNEL_PROGRESS)
    .setSmallIcon(DesignR.drawable.ic_notification)
    .setContentTitle(Strings.assistant)
    .setContentText(PREPARING)
    .setOngoing(true)
    .setOnlyAlertOnce(true)
    .setContentIntent(openApp())
    .build()

internal fun TaskService.answerTooLate() = Handler(Looper.getMainLooper()).post {
    Toast.makeText(this, S.taskEngine.inputTooLate(minutes = INPUT_TIMEOUT_MINUTES), Toast.LENGTH_LONG).show()
}

internal fun TaskService.attentionNotification(run: TaskRun, state: TaskState): Notification? {
    if (!awaitingUser(run, state)) return null
    val quiet = com.shlok.ezer.contracts.CapsuleShowingOwner.ofOrNull(application)?.capsuleShowing?.value == true
    if (state is TaskState.WaitingConfirmation) {
        return ConfirmationNotifier.build(
            this, CHANNEL_ATTENTION, state, TaskService::class.java, ACTION_APPROVE, ACTION_DECLINE, openApp(run.conversationId),
            codeOffset = SLOT_STRIDE * run.slot, runExtra = EXTRA_RUN to run.key, quiet = quiet, approveTaskAction = ACTION_APPROVE_TASK,
        )
    }
    if (state is TaskState.WaitingTakeover && !takeoverFirst(run)) return null
    val (title, text) = when (state) {
        is TaskState.WaitingTakeover -> {
            val extra = when (run.takeover?.problem?.value) {
                Takeover.Problem.MoveToMainFailed -> S.taskEngine.takeoverMoveToMainFailed
                Takeover.Problem.WebBusy -> S.taskEngine.takeoverWebBusy
                Takeover.Problem.MoveBackFailed -> S.taskEngine.takeoverMoveBackFailed
                null -> if (run.takeoverStage.value == Takeover.Stage.HandedOver) S.taskEngine.takeoverHandedOverHint else null
            }
            val payment = TaskStatusCopy.paymentLines(state.item, state.amount, state.address)
            val behind = run.takeover?.let(takeoverQueue::behind) ?: 0
            val waiting = if (behind > 0) S.taskEngine.behind(behind = behind) else null
            takeoverTitle(state.reason) to listOfNotNull(state.message, payment, extra, waiting).joinToString("\n")
        }
        is TaskState.WaitingInput -> S.taskEngine.inputTitle to
            "${state.prompt}\n${S.taskEngine.noAnswerNote(minutes = INPUT_TIMEOUT_MINUTES)}"
        else -> return null
    }
    val b = Notification.Builder(this, CHANNEL_ATTENTION)
        .setSmallIcon(DesignR.drawable.ic_notification)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setCategory(Notification.CATEGORY_REMINDER)
        .setOnlyAlertOnce(true)
        .setContentIntent(openApp(run.conversationId))
        .privateWhenLocked(this, CHANNEL_ATTENTION, S.taskEngine.lockedNeedsYou)
    if (quiet) b.alertQuietly()
    when (state) {
        is TaskState.WaitingTakeover -> takeoverActions(run).forEach(b::addAction)
        is TaskState.WaitingInput -> {
            b.addAction(replyAction(run, state.options))
            state.options.orEmpty().take(2).forEachIndexed { i, o -> b.addAction(answerAction(run, o, i)) }
        }
        else -> Unit
    }
    return b.build()
}

internal fun TaskService.takeoverTitle(reason: String): String {
    val label = when (reason) {
        "captcha" -> S.device.takeoverReasonCaptcha
        "login" -> S.device.takeoverReasonLogin
        "access_blocked" -> S.taskEngine.takeoverReasonAccessBlocked
        "payment" -> S.device.takeoverReasonPayment
        "decision" -> S.device.takeoverReasonDecision
        else -> return S.device.takeoverTitle
    }
    return S.taskEngine.takeoverTitleReason(reason = label)
}

internal fun TaskService.takeoverActions(run: TaskRun): List<Notification.Action> {
    val cancel = action(run, S.device.actionCancelTask, ACTION_CANCEL, 2)
    return if (run.takeoverStage.value == Takeover.Stage.HandedOver) listOf(
        takeoverAction(run, S.device.actionHandBack, ACTION_HAND_BACK, 4),
        takeoverAction(run, S.device.actionFinishedMyself, ACTION_FINISHED_MYSELF, 5),
        cancel,
    ) else listOf(
        takeoverAction(run, S.taskEngine.actionTakeOver, ACTION_TAKE_OVER, 3),
        takeoverAction(run, S.taskEngine.actionSkip, ACTION_SKIP, 7),
        cancel,
    )
}

internal fun TaskService.takeoverAction(run: TaskRun, title: String, action: String, code: Int): Notification.Action {
    val pi = PendingIntent.getActivity(
        this, code + SLOT_STRIDE * run.slot, Intent(this, TakeoverActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_RUN, run.key)
            .apply { run.takeover?.let { putExtra(EXTRA_WAIT_KEY, it.waitKey) } },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return Notification.Action.Builder(null, title, pi).build()
}

internal fun TaskService.replyAction(run: TaskRun, options: List<String>?): Notification.Action {
    val input = RemoteInput.Builder(KEY_REPLY).setLabel(S.taskEngine.replyHint)
        .apply { if (!options.isNullOrEmpty()) setChoices(options.toTypedArray()) }
        .build()
    val pi = PendingIntent.getService(
        this, 6 + SLOT_STRIDE * run.slot, Intent(this, TaskService::class.java).setAction(ACTION_ANSWER).putExtra(EXTRA_RUN, run.key),
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return Notification.Action.Builder(null, S.taskEngine.actionReply, pi).addRemoteInput(input).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAuthenticationRequired(true)
    }.build()
}

internal fun TaskService.answerAction(run: TaskRun, option: String, index: Int): Notification.Action {
    val pi = PendingIntent.getService(
        this, 10 + index + SLOT_STRIDE * run.slot,
        Intent(this, TaskService::class.java).setAction(ACTION_ANSWER).putExtra(EXTRA_ANSWER, option).putExtra(EXTRA_RUN, run.key),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return Notification.Action.Builder(null, option, pi).apply {
        // An answer can decide what the task does next, so whoever finds the locked phone must not give it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAuthenticationRequired(true)
    }.build()
}

internal suspend fun TaskService.prepareResult(run: TaskRun, end: TaskState, deliveryId: String): Delivery.Result {
    val result = resultDelivery(deliveryId, run.conversationId, end, failureStreak(run, end))
    val peer = run.channelPeer ?: ChannelPeer(LocalChannel.ID, "phone-owner", run.conversationId)
    ResultDelivery.prepare(outbox, channelFor(peer), peer, result, run.sharedFiles.value)
    return result
}

internal suspend fun TaskService.notifyResult(run: TaskRun, result: Delivery.Result): DeliveryState {
    val peer = run.channelPeer ?: ChannelPeer(LocalChannel.ID, "phone-owner", run.conversationId)
    val started = SystemClock.elapsedRealtime()
    val delivered = ResultDelivery.send(outbox, channelFor(peer), peer, result)
    val finished = SystemClock.elapsedRealtime()
    val sinceReady = if (run.resultReadyAtMs > 0) finished - run.resultReadyAtMs else -1
    Log.i(TAG, "result $delivered: delivery ${finished - started} ms, since ready $sinceReady ms")
    return delivered
}

internal fun TaskService.failureStreak(run: TaskRun, end: TaskState): Int? {
    val key = run.triggerWindowKey ?: return null
    if (end is TaskState.Succeeded || end == TaskState.Cancelled) return null
    val streak = runCatching { TriggerRuntime.failureStreakBefore(this, key) }.getOrDefault(0) + 1
    return streak.takeIf { it >= FAILURE_STREAK_NOTICE }
}

internal fun TaskService.action(run: TaskRun, title: String, action: String, code: Int): Notification.Action {
    val pi = PendingIntent.getService(
        this, code + SLOT_STRIDE * run.slot, Intent(this, TaskService::class.java).setAction(action).putExtra(EXTRA_RUN, run.key),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return Notification.Action.Builder(null, title, pi).build()
}

fun TaskService.openApp(threadId: String? = null) = openApp(this, threadId)
