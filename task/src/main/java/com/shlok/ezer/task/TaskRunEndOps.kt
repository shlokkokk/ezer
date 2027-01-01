package com.shlok.ezer.task

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service.STOP_FOREGROUND_REMOVE
import android.content.Intent
import android.util.Log
import com.shlok.ezer.contracts.ConversationOps
import com.shlok.ezer.contracts.SharedAttachment
import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.contracts.TaskMemoryAccess
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.context.Conversation
import com.shlok.ezer.core.engine.web.KeptPageClose
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.task.TaskService.Companion.ACTION_CLOSE_KEPT_PAGE
import com.shlok.ezer.task.TaskService.Companion.CHANNEL_PROGRESS
import com.shlok.ezer.task.TaskService.Companion.ID_KEPT
import com.shlok.ezer.task.TaskService.Companion.ID_PROGRESS
import com.shlok.ezer.task.TaskService.Companion.REQUEST_CLOSE_KEPT
import com.shlok.ezer.task.TaskService.Companion.TAG
import com.shlok.ezer.task.TaskService.Companion.answer
import com.shlok.ezer.task.TaskService.Companion.cancel
import com.shlok.ezer.task.TaskService.Companion.openApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun TaskService.summarizeStop(run: TaskRun, runId: String, draft: String?, store: ConversationOps) {
    TaskMemoryAccess.of(this).scope.launch(store.meter(run.conversationId)) {
        try {
            val text = runCatching { run.stopSummary(draft) }.onFailure { EzerLog.w(TAG, "stop summary failed", it) }.getOrNull()
            if (text != null) withContext(Dispatchers.IO) {
                runCatching { store.updateTurn(run.conversationId, runId) { it.copy(outcome = text, outcomeSystemType = null) } }
                    .onFailure { EzerLog.w(TAG, "could not save stop summary", it) }
            }
        } finally {
            taskState._summarizing.update { it - runId }
            taskState._closing.update { it - run.conversationId }
        }
    }
}

internal fun TaskService.summarizeFailure(run: TaskRun, runId: String, reason: String, store: ConversationOps) {
    TaskMemoryAccess.of(this).scope.launch {
        try {
            val text = runCatching { run.checkpointSummary() }
                .onFailure { if (it is CancellationException) throw it; EzerLog.w(TAG, "failure summary failed", it) }.getOrNull()
            if (text != null) withContext(Dispatchers.IO) {
                runCatching { store.updateTurn(run.conversationId, runId) { it.copy(outcome = reason + "\n" + text) } }
                    .onFailure { EzerLog.w(TAG, "could not save failure summary", it) }
            }
        } finally {
            taskState._closing.update { it - run.conversationId }
        }
    }
}

internal fun TaskService.onRunEnded(run: TaskRun, store: ConversationOps) {
    val wasShown = taskState.shownRun === run
    val started = center.onEnded(run)
    run.wakeHandoff?.let { lease ->
        run.wakeHandoff = null
        started.firstOrNull()?.let { it.wakeHandoff = lease } ?: lease.release()
    }
    publishRuns()
    if (wasShown) started.firstOrNull { it.conversationId == run.conversationId }?.show()
    val ready = center.takeReady(run.conversationId)
    if (center.runs().isEmpty()) {
        if (ready.isNotEmpty()) {
            ready.forEach(::startFollowUp)
            return
        }
        mainExecutor.execute { restWhenIdle(run) }
        return
    }
    started.forEach { it.dequeue() }
    if (foreground === run) center.running().firstOrNull()?.let { next ->
        foreground = next
        startInForeground(next, progressNotification(next, next.state.value))
    }
    synchronized(notifyLock) { getSystemService(NotificationManager::class.java).cancel(id(ID_PROGRESS, run)) }
    started.forEach {
        launch(it, store)
        refreshNotifications(it)
    }
    center.queued().forEachIndexed { i, q -> q.queue(i + 1) }
    center.running().forEach(::refreshNotifications)
    ready.forEach(::startFollowUp)
}

/**
 * After the last run: shows the page that stays open, or stops the service. On the main thread, where new tasks come in,
 * and with a second look, so a task that arrived meanwhile is not taken down with the service.
 */
private fun TaskService.restWhenIdle(ended: TaskRun?) {
    if (!scope.isActive || center.runs().isNotEmpty()) return
    val kept = keeper.page.value
    taskState._busy.value = false
    if (kept == null) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
        return
    }
    if (ended == null) return
    synchronized(notifyLock) {
        startForeground(ID_KEPT, keptNotification(kept))
        getSystemService(NotificationManager::class.java).cancel(id(ID_PROGRESS, ended))
    }
    foreground = null
}

internal fun TaskService.onKeptPage(page: com.shlok.ezer.cap.web.KeptPage?) {
    val nm = getSystemService(NotificationManager::class.java)
    synchronized(notifyLock) {
        val idle = center.runs().isEmpty()
        if (page != null) {
            if (idle && foreground == null) startForeground(ID_KEPT, keptNotification(page)) else nm.notify(ID_KEPT, keptNotification(page))
            return
        }
        nm.cancel(ID_KEPT)
        if (!idle || taskState._busy.value) return
    }
    mainExecutor.execute { restWhenIdle(null) }
}

internal fun TaskService.keptNotification(page: com.shlok.ezer.cap.web.KeptPage): Notification {
    val close = PendingIntent.getService(
        this, REQUEST_CLOSE_KEPT, Intent(this, TaskService::class.java).setAction(ACTION_CLOSE_KEPT_PAGE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return Notification.Builder(this, CHANNEL_PROGRESS)
        .setSmallIcon(DesignR.drawable.ic_notification)
        .setContentTitle(S.taskEngine.keptNotifTitle)
        .setContentText(page.host)
        .privateWhenLocked(this, CHANNEL_PROGRESS, S.taskEngine.keptNotifTitle)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setWhen(page.closesAt).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        .setContentIntent(openApp(page.conversationId))
        .addAction(Notification.Action.Builder(null, S.taskEngine.keptClose, close).build())
        .addAction(Notification.Action.Builder(null, S.taskEngine.keptOpenChat, openApp(page.conversationId)).build())
        .build()
}

internal fun TaskService.withKeptState(t: Turn): Turn =
    if (t.keptPage != null && t.keptPageClosed == null && keeper.page.value?.runId != t.runId) t.copy(keptPageClosed = KeptPageClose.AppExit.wire) else t

internal fun TaskService.recordTurn(store: ConversationOps, run: TaskRun, end: TaskState, runId: String?, files: List<SharedFile> = emptyList(),
    audios: List<com.shlok.ezer.core.agent.GeneratedAudio> = emptyList(),
    photos: List<com.shlok.ezer.core.agent.GeneratedPhoto> = emptyList(),
    videos: List<com.shlok.ezer.core.agent.GeneratedVideo> = emptyList(),
    steers: List<String> = emptyList(), groups: List<String> = emptyList(), interrupted: List<String> = emptyList(),
    finished: List<String> = emptyList()) {
    val goal = run.shownGoal
    val turn = when (end) {
        is TaskState.Succeeded -> if (end.doubtful) Turn(goal, end.answer, "unverified", end.note, unconfirmed = end.unconfirmed, verified = false)
            else Turn(goal, end.answer, "succeeded", verified = end.verified.takeIf { end.reviewed })
        is TaskState.Failed -> Turn(goal, end.reason, "failed")
        TaskState.Cancelled -> Turn(goal, Conversation.CANCELLED_OUTCOME, "cancelled", outcomeSystemType = "task_cancelled")
        else -> return
    }.copy(runId = runId, remoteTaskId = run.mcpExternalId, steers = steers, groups = groups, interruptedReplies = interrupted, finishedReplies = finished,
        audios = audios, photos = photos, videos = videos, miniapps = run.miniapps.value)
        .let { t -> keeper.recordFor(runId)?.let { (host, closed) -> t.copy(keptPage = host, keptPageClosed = closed) } ?: t }
    runCatching {
        val attachments = files.map { SharedAttachment(it.name, it.size, it.savedAs, it.uri, it.sha256) }
        // Nothing is said about a chat that was deleted while its task ran.
        if (store.appendWithFiles(run.conversationId, turn, attachments, runEpoch = run.conversationEpoch)) tellParentChat(run, store, end, turn, attachments)
    }
        .onFailure { EzerLog.w(TAG, "could not save conversation turn", it) }
}
