package com.shlok.ezer.task

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.shlok.ezer.contracts.AppLaunchPort
import com.shlok.ezer.contracts.QueuedFollowUp
import com.shlok.ezer.contracts.QueuedSource
import com.shlok.ezer.contracts.TaskNotificationChannels
import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.web.KeptPageClose
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.ChannelInteraction
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.SendOutcome
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.i18n.TaskStatusCopy
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.strings.data
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.takeover.Takeover
import com.shlok.ezer.task.ConfirmationCopy
import com.shlok.ezer.task.ConfirmationNotifier
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

internal fun Notification.Builder.alertQuietly(): Notification.Builder =
    setGroup(QUIET_GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)

private const val QUIET_GROUP = "com.shlok.ezer.quiet"

class TaskService : Service() {
    internal val taskState: TaskCenterState get() = TaskCenterState.of(application)
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    
    internal val lowRam by lazy { getSystemService(ActivityManager::class.java).isLowRamDevice }
    internal val center by lazy {
        val wsOf: (String) -> String = { id -> com.shlok.ezer.contracts.WorkspaceLookup.of(application).workspaceWireOf(id) }
        TaskCenter<TaskRun>(
            ::limit, { it.conversationId }, { it.key }, RunStoreOwner.of(application),
            ResourceScheduler.of(application), FollowUpQueue.of(application),
            workspaceOf = { wsOf(it.conversationId) },
            resolveWorkspace = wsOf,
            seatCount = { seatLimit().max },
        ) { c, g ->
            TaskRun(c, g, this, scope, freeSlot())
        }
    }
    internal val outbox get() = OutboxOwner.of(application)
    internal val localChannel by lazy { localDeliveryChannel() }

    
    @Volatile internal var foreground: TaskRun? = null
    internal val notifyLock = Any()
    @Volatile internal var lastStartId = 0

    internal val clipLock get() = center.clipLock
    internal val takeoverQueue get() = center.takeoverQueue
    internal fun rememberRecord(run: TaskRun, recordId: String) = center.markRecord(run, recordId)
    
    internal val wakeLock by lazy { SharedWakeLock(ScreenWakeLock(this)) }
    
    internal val cpuWake by lazy { SharedWakeLock(CpuWakeLock(this, "Ezer:run")) }

    internal fun reservePackage(pkg: String, runKey: String, stillUsed: () -> Boolean) = center.reserve(pkg, runKey, stillUsed)
    internal fun packageFree(pkg: String, runKey: String, stillUsed: () -> Boolean) = center.appFree(pkg, runKey, stillUsed)
    internal suspend fun awaitPackage(pkg: String, runKey: String, timeoutMs: Long, free: suspend () -> Boolean) =
        center.awaitApp(pkg, runKey, timeoutMs, free)

    
    internal fun interaction(threadId: String, source: ChannelPeer? = null, runKey: String? = null): ChannelInteraction {
        val peer = source ?: ChannelPeer(LocalChannel.ID, "phone-owner", threadId)
        return ChannelInteraction(outbox, channelFor(peer), peer, runKey, remote = source != null,
            confirmText = { S.taskEngine.channelConfirmAsk(action = it) })
    }

    
    internal val keeper get() = (application as com.shlok.ezer.cap.web.WebOwner).pageKeeper

    internal fun otherRunHasDisplay(run: TaskRun) = center.running().any { it !== run && it.displayId.value >= 0 }
    internal fun hasActiveRuns() = center.running().isNotEmpty()
    internal fun hasQueuedRuns() = center.queued().isNotEmpty()

    
    internal val taskRelock = TaskRelock()
    internal val relockMutex = Mutex()

    internal val pocketGuard by lazy { com.shlok.ezer.pocket.PocketGuardManager(this) }

    internal fun publishRuns() {
        val r = center.runs()
        pocketGuard.setTasksActive(center.running().isNotEmpty())
        taskState._runs.value = r
        taskState._activeConversations.value = r.map { it.conversationId }
    }

    internal fun id(base: Int, run: TaskRun) = base + SLOT_STRIDE * run.slot

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
        scope.launch {
            var had = false
            keeper.page.collect { p ->
                if (p == null && !had) return@collect
                had = p != null
                onKeptPage(p)
            }
        }
        RunRecovery.of(application).recover(center.runs().map { RunId(it.key) }.toSet())
    }

    internal fun waitKeyOf(intent: Intent) = intent.getIntExtra(EXTRA_WAIT_KEY, -1).takeIf { it >= 0 }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val run = if (intent?.hasExtra(EXTRA_RUN) == true) intent.getStringExtra(EXTRA_RUN)?.let(center::byKey) else taskState.shownRun
        when (intent?.action) {
            ACTION_START -> begin(intent.getStringExtra(EXTRA_GOAL).orEmpty(), intent.getStringExtra(EXTRA_CONVERSATION),
                messageId = intent.getStringExtra(EXTRA_MESSAGE_ID), brief = intent.getStringExtra(EXTRA_BRIEF))
            ReplyToResult.ACTION -> ReplyToResult.take(this, intent)?.let { begin(com.shlok.ezer.core.engine.miniapp.PageValues.plain(it.text), it.threadId) }
            ACTION_ENQUEUE_FOLLOWUP -> {
                val thread = intent.getStringExtra(EXTRA_CONVERSATION)
                val text = intent.getStringExtra(EXTRA_GOAL).orEmpty()
                val id = intent.getStringExtra(EXTRA_MESSAGE_ID) ?: java.util.UUID.randomUUID().toString()
                val source = QueuedSource.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_SOURCE) }
                    ?: QueuedSource.Explicit
                if (thread != null && text.isNotBlank()) queueFollowUp(thread, text, id, source)
            }
            ACTION_DRAIN_FOLLOWUPS -> drainReady(intent.getStringExtra(EXTRA_CONVERSATION))
            ACTION_START_TRIGGER -> try {
                begin(intent.getStringExtra(EXTRA_GOAL).orEmpty(), intent.getStringExtra(EXTRA_CONVERSATION),
                    provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended),
                    triggerKey = intent.getStringExtra(EXTRA_TRIGGER_KEY),
                    triggerActionGoal = intent.getStringExtra(EXTRA_TRIGGER_ACTION),
                    triggerThreadId = intent.getStringExtra(EXTRA_TRIGGER_THREAD),
                    triggerCondition = intent.getStringExtra(EXTRA_TRIGGER_CONDITION),
                    preauthorizedCallNumber = intent.getStringExtra(EXTRA_PREAUTHORIZED_CALL_NUMBER),
                    miniappScope = intent.getStringExtra(EXTRA_MINIAPP),
                    miniappFeed = intent.getStringExtra(EXTRA_MINIAPP_FEED),
                    channelPeer = triggerChannelPeer(intent))
            } finally { TriggerHandoffWake.release() }
            ACTION_START_MCP -> intent.getStringExtra(EXTRA_MCP_ID)?.let { id ->
                if (RemoteTaskHub.of(application).claimStart(id)) {
                    begin(intent.getStringExtra(EXTRA_GOAL).orEmpty(), intent.getStringExtra(EXTRA_CONVERSATION),
                        provenance = RunProvenance(RunOrigin.Mcp,
                            Attendance.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_ATTENDANCE) } ?: Attendance.Unattended),
                        mcpExternalId = id)
                }
            }
            ACTION_START_CHANNEL -> {
                val peer = ChannelPeer(intent.getStringExtra(EXTRA_CHANNEL_ID).orEmpty(),
                    intent.getStringExtra(EXTRA_PEER_ID).orEmpty(), intent.getStringExtra(EXTRA_CONVERSATION).orEmpty(),
                    intent.getStringExtra(EXTRA_PEER_GROUP), intent.getStringExtra(EXTRA_PEER_REPLY_REFERENCE))
                begin(intent.getStringExtra(EXTRA_GOAL).orEmpty(), peer.threadId,
                    provenance = RunProvenance(RunOrigin.Channel, Attendance.Reachable),
                    channelPeer = peer, channelMessageId = intent.getStringExtra(EXTRA_CHANNEL_MESSAGE_ID))
            }
            ACTION_CANCEL_MCP -> intent.getStringExtra(EXTRA_MCP_ID)?.let { id -> center.runs().firstOrNull { it.mcpExternalId == id } }
                ?.let { r -> if (center.cancelIfQueued(r)) cancelQueued(r) else r.cancel() }
            ACTION_CANCEL -> if (run != null && center.cancelIfQueued(run)) cancelQueued(run) else run?.cancel()
            ACTION_STOP_CHANNEL_THREAD -> stopChannelThread(intent.getStringExtra(EXTRA_CHANNEL_ID).orEmpty(),
                intent.getStringExtra(EXTRA_CONVERSATION).orEmpty())
            ACTION_RESUME -> run?.resume()
            ACTION_TAKE_OVER -> run?.takeOver(waitKeyOf(intent))
            ACTION_HAND_BACK -> run?.handBack(waitKeyOf(intent))
            ACTION_FINISHED_MYSELF -> run?.finishedMyself(waitKeyOf(intent))
            ACTION_SKIP -> run?.skip(waitKeyOf(intent))
            ACTION_PUT_ASIDE -> run?.putAside(waitKeyOf(intent))
            ACTION_ANSWER -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()
                    ?: intent.getStringExtra(EXTRA_ANSWER)
                if (!text.isNullOrBlank()) run?.answer(text.trim(), ::answerTooLate)
            }
            ACTION_CLOSE_KEPT_PAGE -> keeper.close(KeptPageClose.User)
            ACTION_APPROVE, ACTION_APPROVE_TASK, ACTION_DECLINE -> {
                val key = if (intent.hasExtra(ConfirmationNotifier.EXTRA_REQUEST)) intent.getIntExtra(ConfirmationNotifier.EXTRA_REQUEST, 0) else null
                val choice = when (intent.action) {
                    ACTION_APPROVE -> ConfirmChoice.Once
                    ACTION_APPROVE_TASK -> ConfirmChoice.Task
                    else -> ConfirmChoice.Deny
                }
                run?.confirm(choice, key)
            }
        }
        if (!taskState._busy.value && keeper.page.value == null) {
            // Nothing was started: a demonstration is recorded, or the message is known already. Android ends the whole app
            // when a service it was asked to show never showed itself, so show and leave at once.
            if (intent?.action in SHOWN_STARTS) {
                keepForeground()
                stopForeground(STOP_FOREGROUND_REMOVE)
            }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    
    internal fun refreshNotifications(run: TaskRun) {
        synchronized(notifyLock) {
            val shown = run.shownState() ?: return
            if (!shown.isActive() || center.isQueued(run)) return
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(id(ID_PROGRESS, run), progressNotification(run, shown))
            val attention = attentionNotification(run, shown)
            if (attention != null) nm.notify(id(ID_ATTENTION, run), attention) else nm.cancel(id(ID_ATTENTION, run))
        }
    }

    override fun onDestroy() {
        pocketGuard.close()
        TriggerHandoffWake.release()
        scope.cancel()
        keeper.close(KeptPageClose.AppExit)
        getSystemService(NotificationManager::class.java).cancel(ID_KEPT)
        if (center.runs().isNotEmpty()) {
            clearStaleAttention(this)
            center.store.interruptUnfinished()
            val remote = RemoteTaskHub.of(application)
            center.runs().forEach { r -> r.mcpExternalId?.let { remote.ended(it, TaskState.Failed(S.taskEngine.interrupted, FailKind.Interrupted), r.steers.value, r.runId.value, r.sharedFiles.value) } }
            RunRecovery.of(application).settleInterrupted()
            taskState._state.value = TaskState.Failed(S.taskEngine.interrupted, FailKind.Interrupted)
            taskState._runs.value = emptyList()
            taskState._activeConversations.value = emptyList()
            taskState.shownRun = null
        }
        taskState._busy.value = false
        runCatching { TriggerRuntime.recoverAfterServiceStop(this) }
            .onFailure { EzerLog.w(TAG, "could not recover trigger windows after service stop", it) }
        super.onDestroy()
    }

    companion object {
        
        fun ensureChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            val names = mapOf(CHANNEL_PROGRESS to S.taskEngine.channelProgress, CHANNEL_RESULT to S.taskEngine.channelResult, CHANNEL_ATTENTION to S.taskEngine.channelAttention, CHANNEL_COMPUTER to S.taskEngine.channelComputer)
            nm.deleteNotificationChannel(OLD_CHANNEL_RESULT)
            CHANNEL_IMPORTANCE.forEach { (id, importance) -> nm.createNotificationChannel(NotificationChannel(id, names.getValue(id), importance)) }
        }

        
        fun clearStaleAttention(context: Context) = runCatching {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.activeNotifications.filter { staleAttention(it.notification.channelId, it.notification.actions?.isNotEmpty() == true) }
                .forEach { nm.cancel(it.tag, it.id) }
        }

        
        internal fun staleAttention(channel: String?, hasActions: Boolean) = channel == CHANNEL_ATTENTION && hasActions

        fun openApp(context: Context, threadId: String? = null): PendingIntent = PendingIntent.getActivity(
            context, threadId?.hashCode() ?: 0, openAppIntent(context, threadId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        
        fun openAppIntent(context: Context, threadId: String? = null): Intent =
            (context.applicationContext as? AppLaunchPort.Owner)?.appLaunchPort?.openConversationIntent(threadId)
                ?: (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        
        fun nextResultId() = ID_RESULT_FIRST + resultCount.getAndIncrement() % RESULT_IDS

        
        fun notifyDelivery(context: Context, delivery: Delivery, resultId: Int, ownResult: Boolean = true): SendOutcome {
            val nm = context.getSystemService(NotificationManager::class.java)
            val foreground = (context.applicationContext as? AppLaunchPort.Owner)?.appLaunchPort?.isForeground == true
            when (delivery) {
                is Delivery.Result -> if (!foreground && ownResult) nm.notify(resultId, Notification.Builder(context, CHANNEL_RESULT)
                    .setSmallIcon(DesignR.drawable.ic_notification)
                    .setContentTitle(delivery.title)
                    .setContentText(delivery.text)
                    .setStyle(Notification.BigTextStyle().bigText(delivery.text))
                    .setContentIntent(openApp(context, delivery.threadId))
                    .addAction(ReplyToResult.action(context, delivery.threadId, resultId))
                    .privateWhenLocked(context, CHANNEL_RESULT, S.taskEngine.lockedResult)
                    .setAutoCancel(true)
                    .build())
                is Delivery.Notice -> nm.notify(nextResultId(), Notification.Builder(context, CHANNEL_RESULT)
                    .setSmallIcon(DesignR.drawable.ic_notification).setContentTitle(Strings.assistant)
                    .setContentText(delivery.text).setContentIntent(openApp(context, delivery.threadId)).setAutoCancel(true)
                    .privateWhenLocked(context, CHANNEL_RESULT, S.taskEngine.lockedNotice)
                    .build())
                is Delivery.Ask, is Delivery.Progress, is Delivery.Image -> {}
            }
            return SendOutcome.Delivered
        }

        
        const val INPUT_TIMEOUT_MS = AgentLoop.DEFAULT_INPUT_TIMEOUT_MS
        const val INPUT_TIMEOUT_MINUTES = INPUT_TIMEOUT_MS / 60_000
        const val ACTION_START = "com.shlok.ezer.task.START"
        const val ACTION_ENQUEUE_FOLLOWUP = "com.shlok.ezer.task.ENQUEUE_FOLLOWUP"
        const val ACTION_DRAIN_FOLLOWUPS = "com.shlok.ezer.task.DRAIN_FOLLOWUPS"
        const val ACTION_START_TRIGGER = "com.shlok.ezer.task.START_TRIGGER"
        const val ACTION_START_MCP = "com.shlok.ezer.task.START_MCP"
        const val ACTION_START_CHANNEL = "com.shlok.ezer.task.START_CHANNEL"
        /** Sent with `startForegroundService`. */
        private val SHOWN_STARTS = setOf(ACTION_START, ReplyToResult.ACTION, ACTION_START_TRIGGER, ACTION_START_MCP, ACTION_START_CHANNEL)
        const val ACTION_CANCEL_MCP = "com.shlok.ezer.task.CANCEL_MCP"
        const val ACTION_CANCEL = "com.shlok.ezer.task.CANCEL"
        internal const val ACTION_STOP_CHANNEL_THREAD = "com.shlok.ezer.task.STOP_CHANNEL_THREAD"
        const val ACTION_RESUME = "com.shlok.ezer.task.RESUME"
        const val ACTION_TAKE_OVER = "com.shlok.ezer.task.TAKE_OVER"
        const val ACTION_HAND_BACK = "com.shlok.ezer.task.HAND_BACK"
        const val ACTION_FINISHED_MYSELF = "com.shlok.ezer.task.FINISHED_MYSELF"
        const val ACTION_SKIP = "com.shlok.ezer.task.SKIP"
        
        const val ACTION_PUT_ASIDE = "com.shlok.ezer.task.PUT_ASIDE"
        
        const val EXTRA_WAIT_KEY = "com.shlok.ezer.task.WAIT_KEY"
        const val ACTION_ANSWER = "com.shlok.ezer.task.ANSWER"
        const val ACTION_APPROVE = "com.shlok.ezer.task.APPROVE"
        
        const val ACTION_APPROVE_TASK = "com.shlok.ezer.task.APPROVE_TASK"
        
        const val ACTION_CLOSE_KEPT_PAGE = "com.shlok.ezer.task.CLOSE_KEPT_PAGE"
        const val ACTION_DECLINE = "com.shlok.ezer.task.DECLINE"
        
        internal const val FAILURE_STREAK_NOTICE = 3
        internal const val EXTRA_GOAL = "goal"
        internal const val EXTRA_MESSAGE_ID = "message_id"
        internal const val EXTRA_BRIEF = "brief"
        internal const val EXTRA_SOURCE = "source"
        internal const val EXTRA_CONVERSATION = "conversation"
        internal const val EXTRA_TRIGGER_KEY = "trigger_key"
        internal const val EXTRA_TRIGGER_ACTION = "trigger_action"
        internal const val EXTRA_TRIGGER_THREAD = "trigger_thread"
        internal const val EXTRA_TRIGGER_CONDITION = "trigger_condition"
        internal const val EXTRA_PREAUTHORIZED_CALL_NUMBER = "preauthorized_call_number"
        
        internal const val EXTRA_MINIAPP = "miniapp"
        internal const val EXTRA_MINIAPP_FEED = "miniapp_feed"
        internal const val EXTRA_MCP_ID = "mcp_id"
        internal const val EXTRA_ATTENDANCE = "attendance"
        internal const val EXTRA_CHANNEL_ID = "channel_id"
        internal const val EXTRA_PEER_ID = "peer_id"
        
        internal const val EXTRA_PEER_GROUP = "peer_group"
        internal const val EXTRA_PEER_REPLY_REFERENCE = "peer_reply_reference"
        internal const val EXTRA_TRIGGER_CHANNEL_THREAD = "trigger_channel_thread"
        internal const val EXTRA_CHANNEL_MESSAGE_ID = "channel_message_id"
        internal const val EXTRA_ANSWER = "answer"
        
        const val EXTRA_RUN = "com.shlok.ezer.task.RUN"
        
        const val CONFIRM_TIMEOUT_MS = 15 * 60_000L
        internal const val KEY_REPLY = "reply"
        const val CHANNEL_ATTENTION = TaskNotificationChannels.CHANNEL_ATTENTION
        const val CHANNEL_PROGRESS = TaskNotificationChannels.CHANNEL_PROGRESS
        
        const val CHANNEL_COMPUTER = TaskNotificationChannels.CHANNEL_COMPUTER
        const val CHANNEL_RESULT = TaskNotificationChannels.CHANNEL_RESULT
        internal const val OLD_CHANNEL_RESULT = "task_result"
        
        internal val CHANNEL_IMPORTANCE = mapOf(
            CHANNEL_PROGRESS to NotificationManager.IMPORTANCE_LOW,
            CHANNEL_RESULT to NotificationManager.IMPORTANCE_HIGH,
            CHANNEL_ATTENTION to NotificationManager.IMPORTANCE_HIGH,
            CHANNEL_COMPUTER to NotificationManager.IMPORTANCE_MIN,
        )
        internal const val ID_PROGRESS = 1
        internal const val ID_ATTENTION = 3
        
        internal const val ID_KEPT = 4
        
        internal const val ID_RELOCK = 5
        
        internal const val RELOCK_IDLE_GRACE_MS = 5_000L
        
        internal const val RELOCK_POLL_TRIES = 20
        internal const val RELOCK_POLL_MS = 100L
        internal const val REQUEST_CLOSE_KEPT = 99
        
        internal const val SLOT_STRIDE = 100
        
        internal const val ID_RESULT_FIRST = 10_000
        internal const val RESULT_IDS = 1_000
        internal val resultCount = AtomicInteger()
        internal val TAKEOVER_QUEUED: String get() = S.taskEngine.takeoverQueued
        internal const val TAG = "EzerTask"
        val TOO_OLD: String get() = S.taskEngine.tooOld
        internal val PREPARING: String get() = S.platform.runtimePreparing
        val SHELL_DIED: String get() = S.taskEngine.shellDied

        
        internal fun loopMayPublish(state: TaskState) = state.isActive()

        
        fun start(context: Context, goal: String, conversationId: String? = null, messageId: String? = null, brief: String? = null) =
            send(context, startExtras(goal, conversationId, messageId, brief))

        
        fun startFromPage(context: Context, goal: String, conversationId: String) =
            send(context, startExtras(goal, conversationId, null, null, fromPage = true))

        private fun send(context: Context, extras: List<Pair<String, String>>) {
            context.startForegroundService(
                Intent(context, TaskService::class.java).setAction(ACTION_START)
                    .apply { extras.forEach { (k, v) -> putExtra(k, v) } },
            )
        }

        
        internal fun startExtras(goal: String, conversationId: String?, messageId: String?, brief: String?,
            fromPage: Boolean = false): List<Pair<String, String>> =
            listOfNotNull(EXTRA_GOAL to (if (fromPage) goal else PageValues.plain(goal)), conversationId?.let { EXTRA_CONVERSATION to it },
                messageId?.let { EXTRA_MESSAGE_ID to it }, brief?.let { EXTRA_BRIEF to PageValues.plain(it) })

        
        fun enqueueFollowUp(context: Context, conversationId: String, messageId: String, said: String,
            source: QueuedSource = QueuedSource.Explicit, startIfIdle: Boolean = true): Boolean {
            val text = PageValues.plain(said)
            if (text.isBlank()) return false
            val queue = (context.applicationContext as? FollowUpQueue.Owner)?.followUpQueue ?: return false
            val item = QueuedFollowUp(messageId, conversationId, text, System.currentTimeMillis(), source)
            if (!queue.add(item)) return false
            if (startIfIdle) runCatching {
                context.startService(
                    Intent(context, TaskService::class.java).setAction(ACTION_ENQUEUE_FOLLOWUP)
                        .putExtra(EXTRA_GOAL, text).putExtra(EXTRA_CONVERSATION, conversationId)
                        .putExtra(EXTRA_MESSAGE_ID, messageId).putExtra(EXTRA_SOURCE, source.name),
                )
            }
            return true
        }

        
        fun drainFollowUps(context: Context, conversationId: String) {
            val queue = (context.applicationContext as? FollowUpQueue.Owner)?.followUpQueue ?: return
            if (!queue.contains(conversationId)) return
            runCatching {
                context.startService(
                    Intent(context, TaskService::class.java).setAction(ACTION_DRAIN_FOLLOWUPS)
                        .putExtra(EXTRA_CONVERSATION, conversationId),
                )
            }
        }

        
        fun startTrigger(context: Context, goal: String, threadId: String, windowKey: String,
            checkGoal: String? = null, condition: String? = null, preauthorizedCallNumber: String? = null,
            miniappId: String? = null, miniappFeed: String? = null, channelPeer: ChannelPeer? = null) {
            val checking = checkGoal != null
            TriggerHandoffWake.hold(context)
            try {
                context.startForegroundService(Intent(context, TaskService::class.java).setAction(ACTION_START_TRIGGER)
                    .putExtra(EXTRA_GOAL, PageValues.plain(checkGoal ?: goal)).putExtra(EXTRA_CONVERSATION, threadId)
                    .putExtra(EXTRA_TRIGGER_KEY, windowKey).putExtra(EXTRA_TRIGGER_THREAD, threadId)
                    .apply {
                        if (checking) putExtra(EXTRA_TRIGGER_ACTION, PageValues.plain(goal)).putExtra(EXTRA_TRIGGER_CONDITION, condition?.let(PageValues::plain))
                        if (!preauthorizedCallNumber.isNullOrBlank()) {
                            putExtra(EXTRA_PREAUTHORIZED_CALL_NUMBER, preauthorizedCallNumber)
                        }
                        if (miniappId != null) putExtra(EXTRA_MINIAPP, miniappId)
                        if (miniappId != null && miniappFeed != null) putExtra(EXTRA_MINIAPP_FEED, miniappFeed)
                        if (channelPeer != null && !checking) putExtra(EXTRA_CHANNEL_ID, channelPeer.channelId)
                            .putExtra(EXTRA_PEER_ID, channelPeer.peerId).putExtra(EXTRA_TRIGGER_CHANNEL_THREAD, channelPeer.threadId)
                            .putExtra(EXTRA_PEER_GROUP, channelPeer.group)
                    })
            } catch (e: Exception) {
                TriggerHandoffWake.release()
                throw e
            }
        }

        
        fun startChannel(context: Context, peer: ChannelPeer, messageId: String, goal: String) {
            context.startForegroundService(Intent(context, TaskService::class.java).setAction(ACTION_START_CHANNEL)
                .putExtra(EXTRA_GOAL, PageValues.plain(goal)).putExtra(EXTRA_CONVERSATION, peer.threadId)
                .putExtra(EXTRA_CHANNEL_ID, peer.channelId).putExtra(EXTRA_PEER_ID, peer.peerId).putExtra(EXTRA_PEER_GROUP, peer.group)
                .putExtra(EXTRA_PEER_REPLY_REFERENCE, peer.replyReference).putExtra(EXTRA_CHANNEL_MESSAGE_ID, messageId))
        }

        
        fun startMcp(context: Context, goal: String, conversation: String, externalId: String, attendance: Attendance) {
            context.startForegroundService(Intent(context, TaskService::class.java).setAction(ACTION_START_MCP)
                .putExtra(EXTRA_GOAL, PageValues.plain(goal)).putExtra(EXTRA_CONVERSATION, conversation)
                .putExtra(EXTRA_MCP_ID, externalId).putExtra(EXTRA_ATTENDANCE, attendance.name))
        }

        fun cancelMcp(context: Context, externalId: String) {
            val state = TaskCenterState.of(context)
            if (state.runs.value.none { it.mcpExternalId == externalId }) return
            context.startService(Intent(context, TaskService::class.java).setAction(ACTION_CANCEL_MCP)
                .putExtra(EXTRA_MCP_ID, externalId))
        }

        
        fun stopChannelThread(context: Context, peer: ChannelPeer): Int {
            val taskState = (context.applicationContext as? TaskCenterState.Owner)?.taskState ?: return 0
            val queue = (context.applicationContext as? FollowUpQueue.Owner)?.followUpQueue ?: return 0
            val count = taskState.runs.value.count { it.channelPeer.sameThread(peer) } +
                queue.pendingFor(peer.threadId).count { it.channelPeer.sameThread(peer) }
            if (count == 0) return 0
            runCatching {
                context.startService(Intent(context, TaskService::class.java).setAction(ACTION_STOP_CHANNEL_THREAD)
                    .putExtra(EXTRA_CHANNEL_ID, peer.channelId).putExtra(EXTRA_CONVERSATION, peer.threadId))
            }.onFailure { return 0 }
            return count
        }

        
        fun cancel(context: Context, runKey: String? = null) = send(context, ACTION_CANCEL, runKey = runKey)

        
        fun resume(context: Context, runKey: String? = null) = send(context, ACTION_RESUME, runKey = runKey)

        
        fun takeOver(context: Context, waitKey: Int? = null, runKey: String? = null) = send(context, ACTION_TAKE_OVER, waitKey, runKey)

        
        fun handBack(context: Context, waitKey: Int? = null, runKey: String? = null) = send(context, ACTION_HAND_BACK, waitKey, runKey)

        
        fun finishedMyself(context: Context, waitKey: Int? = null, runKey: String? = null) =
            send(context, ACTION_FINISHED_MYSELF, waitKey, runKey)

        
        fun skip(context: Context, waitKey: Int? = null, runKey: String? = null) = send(context, ACTION_SKIP, waitKey, runKey)

        fun putAside(context: Context, waitKey: Int? = null, runKey: String? = null) = send(context, ACTION_PUT_ASIDE, waitKey, runKey)

        
        fun answer(context: Context, text: String, runKey: String? = null) {
            if (!stateFor(context, runKey).isActive()) return
            context.startService(
                Intent(context, TaskService::class.java).setAction(ACTION_ANSWER).putExtra(EXTRA_ANSWER, text)
                    .apply { if (runKey != null) putExtra(EXTRA_RUN, runKey) },
            )
        }

        
        fun approve(context: Context, key: Int, runKey: String? = null) = confirm(context, ACTION_APPROVE, key, runKey)

        
        fun approveForTask(context: Context, key: Int, runKey: String? = null) = confirm(context, ACTION_APPROVE_TASK, key, runKey)

        
        fun decline(context: Context, key: Int, runKey: String? = null) = confirm(context, ACTION_DECLINE, key, runKey)

        internal fun confirm(context: Context, action: String, key: Int, runKey: String?) {
            if (!stateFor(context, runKey).isActive()) return
            context.startService(
                Intent(context, TaskService::class.java).setAction(action).putExtra(ConfirmationNotifier.EXTRA_REQUEST, key)
                    .apply { if (runKey != null) putExtra(EXTRA_RUN, runKey) },
            )
        }

        
        internal fun stateFor(context: Context, runKey: String?): TaskState {
            val state = TaskCenterState.of(context)
            return if (runKey == null) state.state.value else state.runs.value.firstOrNull { it.key == runKey }?.state?.value ?: TaskState.Idle
        }

        
        internal fun send(context: Context, action: String, waitKey: Int? = null, runKey: String? = null) {
            if (!stateFor(context, runKey).isActive()) return
            context.startService(
                Intent(context, TaskService::class.java).setAction(action).apply {
                    if (waitKey != null) putExtra(EXTRA_WAIT_KEY, waitKey)
                    if (runKey != null) putExtra(EXTRA_RUN, runKey)
                },
            )
        }

        fun TaskState.isActive() = when (this) {
            TaskState.Idle, is TaskState.Succeeded, is TaskState.Failed, TaskState.Cancelled -> false
            else -> true
        }

        internal fun resultDelivery(deliveryId: String, threadId: String, end: TaskState, failureStreak: Int?): Delivery.Result {
            val (title, text) = describe(end)
            return if (failureStreak == null) Delivery.Result(deliveryId, threadId, text, title = title)
            else Delivery.Result(deliveryId, threadId, "$text\n${S.taskEngine.triggerFailedStreakHint}",
                title = S.taskEngine.triggerFailedStreak(count = failureStreak))
        }

        
        internal fun describe(state: TaskState, appLabel: (String) -> String = { it }): Pair<String, String> = when (state) {
            TaskState.Idle -> Strings.assistant to ""
            is TaskState.Running -> S.taskEngine.running to (state.progress?.let(TaskStatusCopy::progress) ?: when {
                state.step == 0 -> state.note
                else -> S.taskEngine.stepNote(step = state.step, note = state.note).trimEnd(':', ' ')
            })
            is TaskState.Held -> when {
                state.reason == TaskGate.LOCKED -> S.taskEngine.waitUnlock to S.taskEngine.waitUnlockBody
                state.reason.queued -> S.taskEngine.chatQueued to state.reason.why
                state.reason.waitingSeat -> S.taskEngine.running to state.reason.why
                state.reason.resumable || state.reason.code == TaskGate.SWITCHED_OFF.code -> S.taskEngine.chatPaused to state.reason.why
                else -> S.taskEngine.chatWaitingForYou to state.reason.why
            }
            is TaskState.WaitingTakeover -> S.device.takeoverTitle to state.message
            is TaskState.WaitingInput -> S.taskEngine.inputTitle to state.prompt
            is TaskState.WaitingConfirmation -> ConfirmationCopy.title(state.request) to ConfirmationCopy.body(state.request, state.copyName ?: appLabel(state.request.app))
            is TaskState.Succeeded ->
                if (!state.doubtful) S.taskEngine.done to state.answer
                else S.data.chatUnverified to (state.note?.let { S.taskEngine.reason(reason = it) + "\n" }.orEmpty() + state.answer)
            is TaskState.Failed -> S.taskEngine.notDone to state.reason
            TaskState.Cancelled -> S.taskEngine.stopped to S.taskEngine.stoppedBody
        }
    }
}
