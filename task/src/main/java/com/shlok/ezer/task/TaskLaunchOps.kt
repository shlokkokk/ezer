package com.shlok.ezer.task

import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.i18n.tr
import android.app.NotificationManager
import android.os.RemoteException
import android.util.Log
import android.widget.Toast
import com.shlok.ezer.task.R
import com.shlok.ezer.contracts.ConversationOps
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.contracts.TaskMemoryAccess
import com.shlok.ezer.core.model.ModelSession
import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.trigger.ConditionOutcome
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.DeliveryState
import com.shlok.ezer.core.run.RunDeliveryIds
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunOrigin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.collectLatest
import com.shlok.ezer.pocket.LockTriggerPolicy
import com.shlok.ezer.task.TaskService.Companion.ID_ATTENTION
import com.shlok.ezer.task.TaskService.Companion.TAG
import com.shlok.ezer.task.TaskService.Companion.SHELL_DIED
import com.shlok.ezer.task.TaskService.Companion.start
import com.shlok.ezer.task.TaskService.Companion.cancel
import com.shlok.ezer.task.TaskService.Companion.answer
import com.shlok.ezer.task.TaskService.Companion.describe

internal fun TaskService.teachingBlocks(): Boolean =
    com.shlok.ezer.contracts.TeachBlockOwner.ofOrNull(application)?.teachingBlocksTasks() == true

/** A start rejected before a TaskRun exists still has to close its external owners. */
internal fun TaskService.finishRejectedStart(triggerKey: String?, mcpExternalId: String?) {
    val reason = tr(R.string.teach_blocked_task)
    triggerKey?.let { TriggerRuntime.actionFailed(this, it, reason) }
    mcpExternalId?.let {
        RemoteTaskHub.of(application).ended(
            it, TaskState.Failed(reason, FailKind.Environment), emptyList(),
        )
    }
}

internal fun TaskService.begin(newGoal: String, requestedConversation: String?,
    provenance: RunProvenance = RunProvenance(), triggerKey: String? = null,
    triggerActionGoal: String? = null, triggerThreadId: String? = null, mcpExternalId: String? = null, messageId: String? = null,
    channelPeer: ChannelPeer? = null, channelMessageId: String? = null, triggerCondition: String? = null,
    brief: String? = null, preauthorizedCallNumber: String? = null, miniappScope: String? = null, miniappFeed: String? = null) {
    if (teachingBlocks()) {
        finishRejectedStart(triggerKey, mcpExternalId)
        if (provenance.origin == RunOrigin.Ui) {
            android.widget.Toast.makeText(this, tr(R.string.teach_blocked_task), android.widget.Toast.LENGTH_LONG).show()
        }
        return
    }
    requestedConversation?.let(center::byConversation)?.let { existing ->
        if (provenance.origin == RunOrigin.Ui) {
            if (messageId != null) existing.steer(newGoal, messageId) else existing.steer(newGoal)
            keepForeground()
            return
        }
    }
    if (messageId != null && requestedConversation != null) {
        val item = QueuedFollowUp(messageId, requestedConversation, newGoal, System.currentTimeMillis(), QueuedSource.Fallback,
            provenance = provenance, channelPeer = channelPeer, channelMessageId = channelMessageId)
        startFollowUp(item)
        keepForeground()
        return
    }
    if (triggerKey != null && center.runs().any { it.triggerWindowKey == triggerKey &&
            it.conditionCheck == (triggerActionGoal != null) }) {
        keepForeground()
        return
    }
    startNew(newGoal, requestedConversation, provenance, triggerKey, triggerActionGoal, triggerThreadId, mcpExternalId,
        triggerCondition = triggerCondition, channelPeer = channelPeer, channelMessageId = channelMessageId,
        brief = brief, preauthorizedCallNumber = preauthorizedCallNumber, miniappScope = miniappScope, miniappFeed = miniappFeed)
}

private fun RunProvenance.inChat(peer: ChannelPeer?): RunProvenance = if (peer?.group != null) copy(groupChat = true) else this

private fun TaskService.feedTitle(scope: String?, goal: String): String? = scope?.let {
    runCatching {
        (applicationContext as? com.shlok.ezer.contracts.MiniAppsAccess.Owner)?.miniAppsAccess?.feedRunTitle(it, goal)
    }.getOrNull()
}

internal fun TaskService.startNew(newGoal: String, requestedConversation: String?,
    provenance: RunProvenance = RunProvenance(), triggerKey: String? = null,
    triggerActionGoal: String? = null, triggerThreadId: String? = null, mcpExternalId: String? = null,
    followUp: QueuedFollowUp? = null, triggerCondition: String? = null,
    channelPeer: ChannelPeer? = null, channelMessageId: String? = null,
    brief: String? = null, preauthorizedCallNumber: String? = null, miniappScope: String? = null, miniappFeed: String? = null) {
    if (teachingBlocks()) {
        finishRejectedStart(triggerKey, mcpExternalId)
        if (followUp != null) center.followUps.add(followUp)
        else if (provenance.origin == RunOrigin.Ui) {
            android.widget.Toast.makeText(this, tr(R.string.teach_blocked_task), android.widget.Toast.LENGTH_LONG).show()
        }
        return
    }
    val store = ConversationOps.of(this)
    val conversationId = requestedConversation ?: store.newConversation()
    val epoch = store.epoch(conversationId)
    val queueHere = provenance.origin == RunOrigin.Trigger || provenance.origin == RunOrigin.Mcp || provenance.origin == RunOrigin.Channel
    when (val r = center.tryStart(conversationId, newGoal, queueInConversation = queueHere,
        channelPeer = channelPeer, channelMessageId = channelMessageId, followUp = followUp, epoch = epoch,
        triggerWindowKey = triggerKey, triggerCondition = triggerCondition)) {
        StartResult.DuplicateChannelMessage -> acknowledgeChannel(channelPeer, channelMessageId)
        StartResult.DuplicateFollowUp -> keepForeground()
        StartResult.AlreadyRunningInConversation -> keepForeground()
        is StartResult.Queued -> {
            nameConversation(store, conversationId, newGoal, provenance)
            r.run.conversationEpoch = epoch
            r.run.provenance = provenance.inChat(channelPeer)
            r.run.triggerWindowKey = triggerKey
            r.run.triggerActionGoal = triggerActionGoal
            r.run.triggerCondition = triggerCondition
            r.run.triggerThreadId = triggerThreadId
            r.run.preauthorizedCallNumber = preauthorizedCallNumber
            r.run.miniappScope = miniappScope
            r.run.miniappFeed = miniappFeed
            r.run.feedTitle = feedTitle(miniappScope, newGoal)
            r.run.mcpExternalId = mcpExternalId
            r.run.brief = brief
            r.run.channelPeer = channelPeer
            r.run.channelMessageId = channelMessageId
            acceptChannel(r.run)
            acknowledgeChannel(channelPeer, channelMessageId)
            taskState._busy.value = true
            taskState._conversationId.value = conversationId
            publishRuns()
            if (center.running().none { it.conversationId == conversationId }) r.run.show()
            r.run.queue(r.position)
            keepForeground()
        }
        is StartResult.Started -> {
            nameConversation(store, conversationId, newGoal, provenance)
            taskState._busy.value = true
            taskState._conversationId.value = conversationId
            val run = r.run
            run.conversationEpoch = epoch
            run.provenance = provenance.inChat(channelPeer)
            run.triggerWindowKey = triggerKey
            run.triggerActionGoal = triggerActionGoal
            run.triggerCondition = triggerCondition
            run.triggerThreadId = triggerThreadId
            run.preauthorizedCallNumber = preauthorizedCallNumber
            run.miniappScope = miniappScope
            run.miniappFeed = miniappFeed
            run.feedTitle = feedTitle(miniappScope, newGoal)
            run.mcpExternalId = mcpExternalId
            run.brief = brief
            run.channelPeer = channelPeer
            run.channelMessageId = channelMessageId
            acceptChannel(run)
            acknowledgeChannel(channelPeer, channelMessageId)
            publishRuns()
            run.show()
            val fg = foreground
            if (fg != null && fg !== run && fg in center.running()) keepForeground()
            else {
                foreground = run
                startInForeground(run, progressNotification(run, run.state.value))
            }
            launch(run, store)
        }
    }
}

internal fun TaskService.nameConversation(store: ConversationOps, id: String, first: String, provenance: RunProvenance) {
    if (provenance.origin != RunOrigin.Ui && provenance.origin != RunOrigin.Mcp && provenance.origin != RunOrigin.Channel) return
    scope.launch(Dispatchers.IO + store.meter(id)) {
        runCatching {
            val env = TaskEnvironment.of(this@nameConversation)
            val session = ModelSession.of(id)
            store.ensureTitle(id, first, {
                val choice = store.mainChoice(id)?.let { if (it.isGroup) ModelChoice.Group(it.id) else ModelChoice.Model(it.id) }
                val models = env.modelSnapshot(this@nameConversation, session, choice)
                listOfNotNull(models.oneShotLight, models.oneShotMain)
            }, language = AppLanguage.resolved(this@nameConversation).tag)
        }.onFailure { if (it is CancellationException) throw it }
    }
}

internal fun TaskService.keepForeground() {
    val fg = foreground
    if (fg != null) startInForeground(fg, progressNotification(fg, fg.state.value))
    else startInForeground(null, preparingNotification())
}

internal fun TaskService.launch(run: TaskRun, store: ConversationOps) {
    val service = this
    val cpu = KeepAwake(cpuWake.lease(), scope, keepThroughEnd = true).also { it.onState(run.state.value) }
    val waitingLockWatcher = scope.launch {
        run.state.collectLatest { state ->
            cpu.onState(state)
            if (LockTriggerPolicy.isWaiting(state)) {
                pocketGuard.lockWhileWaitingIfCovered {
                    LockTriggerPolicy.isWaiting(run.state.value) && run in center.running() &&
                        center.running().none { it !== run } && center.queued().isEmpty()
                }
            } else if (state is TaskState.Running) {
                pocketGuard.onTaskResumed()
            }
        }
    }
    val meter = store.meter(run.conversationId)
    run.job = scope.launch(meter) {
        center.markRunning(run)
        val result = try {
            val prior = runCatching { store.turns(run.conversationId) }.getOrDefault(emptyList()).map(::withKeptState)
            run.execute(prior)
        } catch (e: CancellationException) {
            TaskState.Cancelled
        } catch (e: RemoteException) {
            run.shellDied = true
            TaskState.Failed(SHELL_DIED, FailKind.Environment)
        } catch (e: UnattendedLockException) {
            TaskState.Failed(e.message.orEmpty(), FailKind.Environment)
        } catch (e: UnattendedPauseException) {
            TaskState.Failed(e.message.orEmpty(), FailKind.Environment)
        } catch (e: com.shlok.ezer.core.device.access.AppAccessDenied) {
            val reason = when (e.code) {
                "app_blocked" -> tr(R.string.task_app_blocked, e.packageName ?: tr(R.string.task_app_this_app))
                "app_access_protected" -> tr(R.string.task_app_protected)
                else -> tr(R.string.task_app_unverified)
            }
            TaskState.Failed(reason, FailKind.Environment)
        } catch (e: Exception) {
            TaskState.Failed(tr(R.string.task_error, e.message ?: e::class.simpleName), FailKind.Environment)
        }
        val end = if (run.shellDied && result !is TaskState.Succeeded) TaskState.Failed(SHELL_DIED, FailKind.Environment) else result
        val draft = if (end == TaskState.Cancelled) run.draftText() else null
        val stopRunId = run.runId.value?.takeIf { end == TaskState.Cancelled && !run.conditionCheck && run.hasStopMaterial(draft) }
        stopRunId?.let { id -> taskState._summarizing.update { it + id } }
        val failNote = end is TaskState.Failed && !run.conditionCheck && run.runId.value != null
        if (stopRunId != null || failNote) taskState._closing.update { it + run.conversationId }
        run.mcpExternalId?.let { RemoteTaskHub.of(service.application).ended(it, end, run.steers.value, run.runId.value, run.sharedFiles.value) }
        run.end(end)
        if (!run.conditionCheck) recordTurn(store, run, end, run.runId.value, run.sharedFiles.value, run.audios.value, run.photos.value, run.videos.value, run.joinedSteers(), run.usedGroups, run.joinedInterrupted(), run.joinedFinished())
        stopRunId?.let { summarizeStop(run, it, draft, store) }
        if (end is TaskState.Failed && !run.conditionCheck) run.runId.value?.let { summarizeFailure(run, it, end.reason, store) }
        if (run.conditionCheck) {
            val outcome = if (end is TaskState.Succeeded) ConditionOutcome.parse(end.answer)
                else ConditionOutcome.Error((end as? TaskState.Failed)?.reason ?: tr(R.string.task_condition_interrupted))
            TriggerRuntime.checked(service, run.triggerWindowKey.orEmpty(), run.triggerActionGoal.orEmpty(),
                run.triggerThreadId.orEmpty(), outcome)
            if (outcome is ConditionOutcome.Error) {
                val failure = TaskState.Failed(tr(R.string.task_check_unfinished, outcome.reason), FailKind.Environment)
                recordTurn(store, run, failure, run.runId.value, audios = run.audios.value, videos = run.videos.value)
                runCatching { notifyResult(run, prepareResult(run, failure, RunDeliveryIds.condition(run.key))) }
                    .onFailure { EzerLog.w(TAG, "condition failure notification failed", it) }
            }
            center.markDelivered(run)
            if (outcome is ConditionOutcome.Error) withContext(NonCancellable) {
                pocketGuard.lockAfterStopIfCovered {
                    center.running().none { it !== run } && center.queued().isEmpty()
                }
            }
            onRunEnded(run, store)
            return@launch
        }
        val deliveryId = RunDeliveryIds.result(run.key)
        run.clearTakeoverStage()
        synchronized(notifyLock) { getSystemService(NotificationManager::class.java).cancel(id(ID_ATTENTION, run)) }
        var delivered = false
        val app = applicationContext
        runCatching {
            // Persist the whole delivery before marking the result ready; recovery must know about its images too.
            // A storage failure skips sending but must still release this task's slot below.
            val delivery = prepareResult(run, end, deliveryId)
            center.markResult(run, describe(end).second, deliveryId, successful = end is TaskState.Succeeded)
            RunLearning.launchAfter(TaskMemoryAccess.of(service).scope + meter, {
                delivered = notifyResult(run, delivery) == DeliveryState.Delivered
                if (delivered && end !is TaskState.Succeeded) run.triggerWindowKey?.let { key ->
                    runCatching {
                        TriggerRuntime.actionFailed(app, key, describe(end).second)
                    }.onFailure { EzerLog.w(TAG, "could not record trigger result", it) }
                }
            }) {
                val judged = runCatching { run.settleOutcome(end, store) }.onFailure { EzerLog.w(TAG, "outcome judging failed", it) }.getOrNull()
                val notDone = judged?.outcome == RunOutcome.Partial || judged?.outcome == RunOutcome.NotPossible
                if (delivered && notDone && end is TaskState.Succeeded) run.triggerWindowKey?.let { key ->
                    runCatching { TriggerRuntime.actionFailed(app, key, judged?.reason?.ifBlank { null } ?: describe(end).second) }
                        .onFailure { EzerLog.w(TAG, "could not downgrade trigger result", it) }
                } else if (delivered && end is TaskState.Succeeded) run.triggerWindowKey?.let { key ->
                    runCatching { TriggerRuntime.delivered(app, key) }
                        .onFailure { EzerLog.w(TAG, "could not record trigger result", it) }
                }
                if (run.provenance.origin == RunOrigin.Ui) runCatching { run.learnAfter(end, judged?.outcome, store) }
                    .onFailure { EzerLog.w(TAG, "learning after run failed", it) }
            }
        }.onFailure { EzerLog.w(TAG, "result notification failed", it) }
        if (delivered) center.markDelivered(run)
        if (LockTriggerPolicy.shouldCheck(end)) {
            withContext(NonCancellable) {
                pocketGuard.lockAfterStopIfCovered {
                    center.running().none { it !== run } && center.queued().isEmpty()
                }
            }
        }
        onRunEnded(run, store)
    }
    run.job?.invokeOnCompletion { waitingLockWatcher.cancel(); cpu.close(); run.wakeHandoff?.release(); run.wakeHandoff = null }
}
