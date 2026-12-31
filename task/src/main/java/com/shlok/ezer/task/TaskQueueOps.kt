package com.shlok.ezer.task

import android.os.Build
import com.shlok.ezer.contracts.ConversationOps
import com.shlok.ezer.contracts.QueuedFollowUp
import com.shlok.ezer.contracts.QueuedSource
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.context.Conversation
import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.RunDeliveryIds
import com.shlok.ezer.core.run.SendOutcome
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.task.TaskService.Companion.TAG
import com.shlok.ezer.task.TaskService.Companion.nextResultId
import com.shlok.ezer.task.TaskService.Companion.notifyDelivery
import com.shlok.ezer.task.TaskService.Companion.start
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

internal fun TaskService.localDeliveryChannel() = LocalChannel { _, delivery ->
    if (delivery is Delivery.Ask) {
        center.byConversation(delivery.threadId)?.let(::refreshNotifications)
        SendOutcome.Delivered
    } else {
        val run = center.byConversation(delivery.threadId)
        val resultId = nextResultId()
        val own = delivery !is Delivery.Result ||
            ownResultNotice(delivery, run?.key, run?.state?.value ?: TaskState.Idle,
                com.shlok.ezer.contracts.DeskReportingOwner.of(application).deskReportsEnding)
        notifyDelivery(this, delivery, resultId, ownResult = own)
    }
}

internal fun ownResultNotice(
    delivery: Delivery.Result,
    runKey: String?,
    end: TaskState,
    deskReportsEnding: (runKey: String, end: TaskState) -> Boolean,
): Boolean = delivery.restored || runKey == null || !deskReportsEnding(runKey, end)

internal fun TaskService.limit(): ParallelLimit =
    ParallelLimit(TaskCapacity.max(lowRam), null).also { taskState._parallelLimit.value = it }

internal fun TaskService.seatLimit(): ParallelLimit =
    ParallelCapability.detect(Build.VERSION.SDK_INT, lowRam, ParallelCapability.DEFAULT_MAX)

internal fun TaskService.freeSlot(): Int {
    val used = center.runs().map { it.slot }.toSet()
    return generateSequence(0) { it + 1 }.first { it !in used }
}

internal fun TaskService.deferMessage(threadId: String, text: String, messageId: String) {
    val item = QueuedFollowUp(messageId, threadId, text, System.currentTimeMillis(), QueuedSource.Fallback)
    if (center.deferOrStart(threadId, text, messageId, QueuedSource.Fallback)) startFollowUp(item)
    else keepForeground()
}

internal fun TaskService.queueFollowUp(threadId: String, text: String, messageId: String, source: QueuedSource) {
    val item = QueuedFollowUp(messageId, threadId, text, System.currentTimeMillis(), source)
    if (center.deferOrStart(threadId, text, messageId, source)) {
        startFollowUp(item)
    } else {
        keepForeground()
    }
}

internal fun TaskService.drainReady(conversationId: String?) {
    if (teachingBlocks()) return
    center.takeReady(conversationId).forEach(::startFollowUp)
}

internal fun TaskService.startFollowUp(item: QueuedFollowUp) {
    if (!center.persistFollowUp(item)) return
    runCatching {
        startNew(item.text, item.conversationId, provenance = item.provenance, followUp = item,
            channelPeer = item.channelPeer, channelMessageId = item.channelMessageId)
    }.onFailure { center.followUps.add(item) }
}

internal fun TaskService.channelFor(peer: ChannelPeer): Channel = when (peer.channelId) {
    LocalChannel.ID -> localChannel
    else -> checkNotNull(
        (applicationContext as? com.shlok.ezer.contracts.ChannelTaskAccess.Owner)?.channelTaskAccess?.channelFor(peer.channelId),
    ) {
        "unknown channel ${peer.channelId}"
    }
}

internal fun TaskService.triggerChannelPeer(intent: android.content.Intent): ChannelPeer? {
    val id = intent.getStringExtra(TaskService.EXTRA_CHANNEL_ID) ?: return null
    val peer = ChannelPeer(id, intent.getStringExtra(TaskService.EXTRA_PEER_ID).orEmpty(),
        intent.getStringExtra(TaskService.EXTRA_TRIGGER_CHANNEL_THREAD).orEmpty(), intent.getStringExtra(TaskService.EXTRA_PEER_GROUP))
    val channel = (applicationContext as? com.shlok.ezer.contracts.ChannelTaskAccess.Owner)
        ?.channelTaskAccess?.channelFor(id) ?: return null
    return peer.takeIf { runCatching { channel.isAlive(it) }.getOrDefault(false) }
}

internal fun TaskService.acknowledgeChannel(peer: ChannelPeer?, messageId: String?) {
    if (peer != null && messageId != null) channelFor(peer).acknowledge(messageId)
}

internal fun TaskService.acceptChannel(run: TaskRun) {
    val peer = run.channelPeer ?: return
    if (run.provenance.origin == com.shlok.ezer.core.run.RunOrigin.Trigger) return
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        outbox.deliver(channelFor(peer), peer,
            Delivery.Notice(RunDeliveryIds.accepted(run.key), peer.threadId, S.taskEngine.channelTaskAccepted))
    }
}

internal fun TaskService.cancelQueued(run: TaskRun) {
    run.handoffUnconsumed(cancelled = true)
    run.mcpExternalId?.let { RemoteTaskHub.of(application).ended(it, TaskState.Cancelled, run.steers.value, run.runId.value, run.sharedFiles.value) }
    run.triggerWindowKey?.let { key ->
        TriggerRuntime.actionFailed(this, key, Conversation.CANCELLED_OUTCOME)
    }
    run.end(TaskState.Cancelled)
    recordTurn(ConversationOps.of(this), run, TaskState.Cancelled, null, audios = run.audios.value, videos = run.videos.value)
    run.mcpExternalId = null
    publishRuns()
    tellChannelCancelledWhileQueued(run)
    center.queued().forEachIndexed { i, q -> q.queue(i + 1) }
    drainReady(run.conversationId)
}

internal fun TaskService.tellChannelCancelledWhileQueued(run: TaskRun) {
    val peer = run.channelPeer ?: return
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        runCatching { outbox.deliver(channelFor(peer), peer, queuedCancelDelivery(peer, run.key, run.conversationId)) }
            .onFailure { EzerLog.w(TAG, "queued cancel notice failed", it) }
    }
}
