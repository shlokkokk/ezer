package com.shlok.ezer.capsule

import com.shlok.ezer.task.modelSwitches
import com.shlok.ezer.core.engine.model.ModelSwitch
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.capsule
import com.shlok.ezer.ui.components.showNotice
import android.animation.ValueAnimator
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.util.TypedValue
import android.view.Gravity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.snapshotFlow
import android.graphics.Rect
import com.shlok.ezer.record.RunRecordStore
import com.shlok.ezer.cap.web.KeptPage
import com.shlok.ezer.core.engine.web.KeptPageClose
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.CurrentChat
import kotlinx.coroutines.withContext
import com.shlok.ezer.cap.phone.a11y.OverlayDrag
import com.shlok.ezer.cap.phone.a11y.OverlayHold
import com.shlok.ezer.cap.phone.a11y.OverlayPlacement
import com.shlok.ezer.cap.phone.a11y.OverlayWindow
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.capsule.CapsulePrefs
import com.shlok.ezer.chat.ChatReduce
import com.shlok.ezer.task.DeviceStateWatcher
import com.shlok.ezer.task.TaskCenterState
import com.shlok.ezer.task.TaskRun
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.task.TaskService.Companion.isActive
import com.shlok.ezer.takeover.TakeoverQueue
import com.shlok.ezer.chat.FollowUpMode
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.i18n.ToolLabels
import com.shlok.ezer.voice.HoldTalk
import com.shlok.ezer.voice.TalkDrop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

class CapsuleController(
    internal val context: Context,
    internal val tasks: TaskCenterState,
    internal val foreground: AppForeground,
    
    internal val takeoverQueue: TakeoverQueue,
) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val model = CapsuleModel(::reasonLabel)
    internal val flags = CapsulePrefs.get(context)
    
    internal val keeper get() = (context.applicationContext as com.shlok.ezer.cap.web.WebOwner).pageKeeper
    internal val toolLabels by lazy { ToolLabels() }
    
    internal val exchanges = HashMap<String, Exchange>()

    internal var view by mutableStateOf<CapsuleView.Shown?>(null)
    internal var card by mutableStateOf<CardView?>(null)
    
    internal var followUps by mutableStateOf<List<com.shlok.ezer.contracts.QueuedFollowUp>>(emptyList())

    /** Jobs that go on with a backup model right now, by conversation. */
    internal var switches by mutableStateOf<Map<String, List<ModelSwitch>>>(emptyMap())
    internal var preview by mutableStateOf<Bitmap?>(null)
    internal var zoomed by mutableStateOf(false)
    internal var dock by mutableStateOf(flags.capsuleDock())
    internal var style by mutableStateOf(flags.capsuleStyle())
    internal var edgeHidden by mutableStateOf(false)
    internal var inputUi by mutableStateOf(CardInputUi())
    
    internal var flash by mutableIntStateOf(0)
    
    internal var arcOpen by mutableStateOf(false)
    internal var arcItems by mutableStateOf<List<ArcItem>>(emptyList())
    internal var arcFrame by mutableStateOf<ArcFrame?>(null)
    
    internal var arcClosing by mutableStateOf(false)
    
    internal var arcFoot: IntSize? = null
    
    internal var launching by mutableStateOf(false)
    internal var launchJob: Job? = null

    
    internal var capturing = false
    
    internal val regionSession = com.shlok.ezer.capsule.region.RegionSession()
    
    internal var follow: String? = null

    /** What can be changed to on the card. */
    internal var taskList by mutableStateOf<List<CardTask>>(emptyList())
    internal val drafts = CardDrafts()
    
    internal var idle: CardView.Chat? = null
    
    internal var pinned: CardView.Chat? = null
    
    
    internal var miniAppNames: Map<String, String>? = null
    internal var savedList by mutableStateOf(false)
    
    internal var savedFill by mutableStateOf<SavedFill?>(null)

    
    internal val talk = HoldTalk(context, { com.shlok.ezer.voice.VoiceInput.of(context) }, scope, ::spoken)
    internal var talkIdle: Deferred<CardView.Chat>? = null
    
    /** The task the words are for. It is settled when the user starts to speak. */
    internal var talkFor: ((CardView.Chat?) -> CardView?)? = null
    internal var talkInto by mutableStateOf<CardView.Chat?>(null)
    
    internal var note by mutableStateOf<CapsuleNote?>(null)
    internal var noteJob: Job? = null
    internal var noteCount = 0

    
    internal var thread by mutableStateOf<ChatThread?>(null)
    internal var threadOf: String? = null
    internal var past: List<PastTurn>? = null
    
    internal var pastTitle: String? = null
    internal var shownTurns = CapsuleThreads.PAGE
    internal var threadMark: Any? = null
    internal var threadJob: Job? = null
    internal val placesOf = HashMap<String, List<String>>()
    internal val runRecords: RunRecordStore get() = RunRecordStore.of(context)

    
    internal var cardHeight by mutableIntStateOf(0)
    internal var cardFraction = flags.capsuleCardFraction()
    
    internal var cardHandle: Rect? = null
    
    internal var imeTop: Int? = null
    
    internal var cardImeTop: Int? = null
    internal var imeJob: Job? = null

    
    internal var alpha by mutableStateOf(1f)
    internal var lastActive = 0L
    internal var look: CapsuleLook? = null
    internal var lastLook: CapsuleLook? = null
    internal var fadeJob: Job? = null

    
    internal var expanded = false
    internal var closing by mutableStateOf(false)
    
    internal var cardOut by mutableStateOf(false)
    
    internal var anchorY = 0
    internal var cardTop by mutableIntStateOf(0)
    internal var previewKey: String? = null
    internal var previewJob: Job? = null

    
    internal var barFraction = 0f
    internal var dragging = false
    
    internal var revealInstant by mutableStateOf(false)
    
    internal var tucking by mutableStateOf(false)
    
    internal var tuckPending by mutableStateOf(false)
    internal var tuckJob: Job? = null
    internal var dragStartX = 0
    internal var dragStartY = 0
    internal var placedY = 0
    
    internal var cardY = 0
    internal var snap: ValueAnimator? = null

    
    internal var window: OverlayWindow? = null
    internal var cardWindow: OverlayWindow? = null
    
    internal var arcWindow: OverlayWindow? = null
    
    internal var panelWindow: OverlayWindow? = null
    
    internal var windowOn: ScreenAccessibility? = null
    
    internal var failedOn: ScreenAccessibility? = null
    internal var tick: Job? = null
    internal val ticks = MutableStateFlow(0)
    internal var last: Snapshot? = null

    internal val _showing = MutableStateFlow(false)
    
    val showing: StateFlow<Boolean> = _showing.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        val screen = DeviceStateWatcher(context) { -1 }
        val mode = flags.capsuleModeChanges()
        val fullscreen = combine(flags.capsuleHideFullscreenChanges(), ScreenAccessibility.instance, mode) { enabled, service, m ->
            service.takeIf { enabled && m != CapsuleMode.Off }
        }.flatMapLatest { service -> service?.overlays()?.fullscreenChanges() ?: flowOf(false) }
        scope.launch {
            combine(
                combine(
                    runs(),
                    combine(
                        mode,
                        flags.capsuleIdleOpacityChanges(),
                        flags.capsuleHideAtEdgeChanges(),
                        flags.capsuleCardScaleChanges(),
                    ) { m, opacity, hideAtEdge, cardScale -> RenderSettings(m, opacity, hideAtEdge, cardScale) },
                    foreground.visible, screen.locked, ScreenAccessibility.instance,
                ) { r, settings, f, l, a ->
                    Snapshot(r, settings.mode, f, l, a,
                        opacity = settings.opacity, hideAtEdge = settings.hideAtEdge, cardScale = settings.cardScale)
                }.combine(fullscreen) { s, full -> s.copy(fullscreen = full) },
                ticks,
                keeper.page,
                com.shlok.ezer.contracts.NoticeHintAccess.of(context).unseenCount(),
            ) { s, _, kept, notices -> s.copy(kept = kept, notices = notices) }
                .combine(ConversationStore.shared(context).current) { s, current -> s.copy(viewing = (current as? CurrentChat.Open)?.id) }
                .collect(::render)
        }
        scope.launch { flags.capsuleHoldToTalkChanges().collect { applyDrag() } }
        scope.launch {
            flags.capsuleStyleChanges().collect { next ->
                if (style != next) {
                    style = next
                    if (next == CapsuleStyle.DynamicIsland) {
                        tuckJob?.cancel()
                        tucking = false
                        tuckPending = false
                        edgeHidden = false
                    }
                    applyDrag()
                    place()
                }
            }
        }
        scope.launch { flags.capsuleSlotsChanges().collect { refreshMiniApps(); if (arcOpen && !arcClosing) layoutArc() } }
        scope.launch { com.shlok.ezer.contracts.MiniAppsAccess.of(context).changes.collect { refreshMiniApps() } }
        scope.launch { snapshotFlow { talk.active to talkCancellable() }.collect { syncPanelWindow() } }
        scope.launch { com.shlok.ezer.task.FollowUpQueue.of(context).changes.collect { followUps = it } }
        scope.launch { tasks.modelSwitches(scope).collect { switches = it } }
        scope.launch { tasks.summarizing.collect { threadOf?.let(::loadPast) } }
        scope.launch { ConversationStore.shared(context).deletions.collect(::forget) }
        scope.launch {
            val store = ConversationStore.shared(context)
            store.changes.collect { id ->
                if (id != threadOf) return@collect
                val title = withContext(Dispatchers.IO) { store.title(id) }
                if (id == threadOf && title != pastTitle) {
                    pastTitle = title
                    rebuildThread()
                }
            }
        }
        context.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                closeArc(instant = true)
                cardImeTop = null
                place()
                scope.launch {
                    delay(ROTATE_SETTLE_MS)
                    place()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        })
    }

    
    fun stopNow() {
        hide(clearLastLook = true)
    }

    internal data class RenderSettings(
        val mode: CapsuleMode,
        val opacity: CapsuleIdleOpacity,
        val hideAtEdge: Boolean,
        val cardScale: CapsuleCardScale,
    )

    internal data class Snapshot(
        val runs: List<CapsuleRun>, val mode: CapsuleMode, val ezerInForeground: Boolean, val locked: Boolean,
        val service: ScreenAccessibility?,
        
        val kept: KeptPage? = null,
        val opacity: CapsuleIdleOpacity = CapsuleIdleOpacity.DEFAULT,
        val notices: Int = 0,
        
        val cardScale: CapsuleCardScale = CapsuleCardScale.DEFAULT,
        val hideAtEdge: Boolean = false,
        val fullscreen: Boolean = false,
        
        val viewing: String? = null,
    )

    
    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun runs(): Flow<List<CapsuleRun>> {
        var previous = emptyList<TaskRun>()
        return tasks.runs.flatMapLatest { current ->
            val gone = previous.filter { r -> current.none { it === r } && !r.state.value.isActive() }
            previous = current
            val all = current + gone
            exchanges.keys.retainAll(all.map { it.key }.toSet())
            if (all.isEmpty()) flowOf(emptyList())
            else combine(all.map { r ->
                combine(r.state, r.takeoverStage, r.activities, r.displayId, r.webOpen) { s, st, acts, display, web ->
                    CapsuleRun(
                        r.key, r.conversationId, s, st, r.shownGoal, exchange(r, s, acts),
                        runId = r.runId.value, onScreen = display >= 0 || web,
                    )
                }.combine(r.steers) { c, steers -> c.copy(steers = steers) }
            }) { it.toList() }.combine(takeoverQueue.changes) { list, _ ->
                list.map { c ->
                    val owner = all.firstOrNull { it.key == c.key }?.takeover ?: return@map c
                    val ahead = takeoverQueue.ahead(owner)
                    if (ahead < 0) c else c.copy(queueAhead = ahead, queueBehind = takeoverQueue.behind(owner))
                }
            }
        }
    }

    internal fun exchange(r: TaskRun, s: TaskState, acts: List<RunEvent.Activity>): Exchange {
        val before = exchanges[r.key] ?: Exchange(r.shownGoal, emptyList(), ExchangeStatus.Working, live = true)
        return ChatReduce.reduce(before.copy(activities = acts), s, ::appLabel, toolLabels::label).also { exchanges[r.key] = it }
    }

    
    fun yieldToTeaching() {
        if (expanded) collapse()
    }

    
    internal val cardDrag = object : OverlayDrag {
        override fun start() {
            dragging = true
            dragStartY = cardY
        }

        override fun move(dx: Float, dy: Float) {
            val w = cardWindow ?: return
            val a = cardArea() ?: return
            if (!dragging) return
            val base = area(ime = false) ?: a
            w.place(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, CardDocking.dragY(dragStartY, dy, base, a, cardFull(base), w.height)))
        }

        override fun end(dx: Float, dy: Float) {
            val w = cardWindow
            val a = cardArea()
            val was = dragging
            dragging = false
            if (!was || w == null || a == null) return
            val base = area(ime = false) ?: a
            val full = cardFull(base)
            cardFraction = CardDocking.release(CardDocking.dragY(dragStartY, dy, base, a, full, w.height), base, full)
            flags.setCapsuleCardFraction(cardFraction)
            place()
        }
    }

    
    internal val drag = object : OverlayDrag {
        override fun start() {
            val w = window ?: return
            val a = area() ?: return
            snap?.cancel()
            val wasHidden = edgeHidden || tuckPending
            tuckPending = false
            dragging = true
            revealInstant = wasHidden
            wake()
            dragStartX = if (wasHidden) CapsuleDocking.tuckedX(dock.side, a, w.width)
                else CapsuleDocking.dockedX(dock.side, a, w.width)
            dragStartY = placedY
        }

        override fun move(dx: Float, dy: Float) {
            val w = window ?: return
            val a = area() ?: return
            if (!dragging) return
            val y = CapsuleDocking.fitY(dragStartY + dy.toInt(), a, w.height)
            if (isBar() || style == CapsuleStyle.DynamicIsland) w.place(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, y))
            else w.place(OverlayPlacement(Gravity.TOP or Gravity.LEFT, CapsuleDocking.dragX(dragStartX + dx.toInt(), a, w.width), y))
        }

        override fun end(dx: Float, dy: Float) {
            val w = window
            val a = area()
            if (!dragging || w == null || a == null) {
                dragging = false
                revealInstant = false
                return
            }
            dragging = false
            revealInstant = false
            val y = CapsuleDocking.fitY(dragStartY + dy.toInt(), a, w.height)
            if (isBar() || style == CapsuleStyle.DynamicIsland) {
                if (isBar()) barFraction = CapsuleDocking.fraction(y, a, dp(BAR_DP))
                place()
                return
            }
            val x = CapsuleDocking.dragX(dragStartX + dx.toInt(), a, w.width)
            val base = area(ime = false) ?: a
            dock = CapsuleDocking.release(x, y, w.width, w.height, a, base)
            flags.setCapsuleDock(dock)
            wake()
            snapTo(x, y, CapsuleDocking.dockedX(dock.side, a, w.width))
        }
    }

    
    internal val talkHold = object : OverlayHold {
        override fun start(rawX: Float, rawY: Float) = beginTalk(byTouch = true)

        override fun move(rawX: Float, rawY: Float) {
            if (talk.byTouch) talk.move(rawX, rawY, dp(TARGET_SLOP_DP))
        }

        override fun end(rawX: Float, rawY: Float) {
            if (!talk.byTouch) return
            talk.finish(TalkDrop.at(rawX, rawY, talk.cancelAt, talk.editAt, dp(TARGET_SLOP_DP)))
        }

        override fun cancel() {
            if (talk.byTouch) talk.abort()
        }
    }

    
    internal val ignoreHold = object : OverlayHold {
        override fun start(rawX: Float, rawY: Float) = Unit
        override fun move(rawX: Float, rawY: Float) = Unit
        override fun end(rawX: Float, rawY: Float) = Unit
        override fun cancel() = Unit
        override val haptic = false
    }

    internal val actions = object : CardActions {
        override fun collapse() = this@CapsuleController.collapse()
        override fun stop(runKey: String) = TaskService.cancel(context, runKey)
        override fun takeOver(runKey: String) {
            TaskService.takeOver(context, waitKey = runFor(runKey)?.takeover?.waitKey, runKey = runKey)
            collapse()
        }
        override fun resume(runKey: String) = TaskService.resume(context, runKey)
        override fun answer(runKey: String, text: String) = TaskService.answer(context, text, runKey)
        override fun approve(runKey: String, requestKey: Int) {
            if (seenClearly()) TaskService.approve(context, requestKey, runKey)
        }
        override fun approveForTask(runKey: String, requestKey: Int) {
            if (seenClearly()) TaskService.approveForTask(context, requestKey, runKey)
        }

        /** Another app can draw something harmless over the question. Then only the notification or Ezer itself can allow it. */
        private fun seenClearly(): Boolean {
            val clear = cardWindow?.covered != true
            if (!clear) context.showNotice(S.capsule.cardCovered, long = true)
            return clear
        }
        override fun decline(runKey: String, requestKey: Int) = TaskService.decline(context, requestKey, runKey)
        override fun openEzer(conversationId: String) {
            open(conversationId)
            collapse()
        }
        override fun zoom(on: Boolean) = this@CapsuleController.zoom(on)
        override fun openInput() = this@CapsuleController.openInput()
        override fun draft(text: String) {
            inputUi = inputUi.copy(draft = text)
        }
        override fun send() = this@CapsuleController.send()
        override fun showTask(conversationId: String) = this@CapsuleController.showTask(conversationId)
        override fun freshChat(fresh: Boolean) = this@CapsuleController.freshChat(fresh)
        override fun loadEarlier() = this@CapsuleController.loadEarlier()
        override fun captureScreen() = captureForCard()
        override fun captureRegion() = startRegionCapture()
        override fun dropScreen() {
            inputUi = inputUi.copy(screen = null)
        }
        override fun setFollowUpMode(mode: FollowUpMode) {
            inputUi = inputUi.copy(followUpMode = mode)
        }
        override fun closeKeptPage() {
            keeper.close(KeptPageClose.User)
            collapse()
        }
        override fun teach() {
            openTeach(inputUi.draft.trim().takeIf { it.isNotEmpty() })
            collapse()
        }
        override fun voiceChat() {
            val intent = com.shlok.ezer.task.TaskService.openAppIntent(context)
                .putExtra(com.shlok.ezer.contracts.AppIntentExtras.EXTRA_OPEN_VOICE_CALL, true)
                .putExtra(com.shlok.ezer.contracts.AppIntentExtras.EXTRA_VOICE_CALL_PASS, com.shlok.ezer.contracts.OwnVoiceCallTap.newPass())
            runCatching { context.startActivity(intent) }
            collapse()
        }
        override fun hideCapsule() {
            flags.setCapsuleMode(CapsuleMode.Off)
            android.widget.Toast.makeText(context, CardCopy.hiddenHint(tile = CapsuleTileService.isAvailable(context)), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    internal fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    internal companion object {
        const val TAG = "EzerCapsule"
        
        const val EDGE_MARGIN_DP = 12
        const val TOP_GAP_DP = 8
        
        const val PILL_DP = 40 + 16
        
        const val BALL_DP = 40 + 16
        
        const val SLIVER_DP = 20
        const val BAR_DP = 48 + 16
        const val SNAP_MS = 220L
        
        const val TUCK_COMMIT_MS = 50L

        const val ROTATE_SETTLE_MS = 300L
        
        const val IME_SHRINK_JUMP_DP = 120
        
        const val TARGET_SLOP_DP = 14
        
        const val NOTE_SENT_MS = 1_500L
        const val NOTE_SHORT_MS = 2_000L
        const val NOTE_LONG_MS = 3_500L
        
        const val IME_GONE_MS = 700L
        const val IME_POLL_MS = 30L
    }
}

internal data class CapsuleWindowVisibility(val capsule: Boolean, val card: Boolean)

internal fun capsuleWindowVisibility(
    expanded: Boolean, cardOut: Boolean, closing: Boolean, arcOpen: Boolean, arcClosing: Boolean = false, launching: Boolean = false,
): CapsuleWindowVisibility =
    CapsuleWindowVisibility(capsule = !launching && (!arcOpen || arcClosing) && (!expanded || !cardOut || closing), card = expanded)

internal data class CapsuleNote(val text: String, val kind: CapsuleKind, val opensEzer: Boolean, val id: Int)
