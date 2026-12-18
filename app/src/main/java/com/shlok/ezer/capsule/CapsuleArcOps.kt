package com.shlok.ezer.capsule

import android.view.Gravity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.shlok.ezer.EzerApp
import com.shlok.ezer.miniapp.MiniAppActivity
import com.shlok.ezer.miniapp.MiniApps
import com.shlok.ezer.chat.ui.ChatCopy
import com.shlok.ezer.settings.RecommendedTask
import com.shlok.ezer.cap.phone.a11y.OverlayPlacement
import com.shlok.ezer.capsule.CapsuleController.Companion.BALL_DP
import com.shlok.ezer.capsule.CapsuleController.Companion.EDGE_MARGIN_DP
import com.shlok.ezer.capsule.CapsuleController.Companion.NOTE_SENT_MS
import com.shlok.ezer.ui.theme.animationsOff
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ArcFrame(
    val side: DockSide,
    val spots: List<ArcSpot>,
    val from: ArcSpot,
    val reach: Int,
    val cover: ArcSpot,
    val placement: OverlayPlacement,
) {
    companion object {
        
        fun of(
            screen: List<ArcSpot>, side: DockSide, cx: Int, cy: Int, screenWidth: Int, inner: Int, half: Int, pad: Int, keep: IntRect,
        ): ArcFrame? {
            if (screen.isEmpty()) return null
            val top = minOf(screen.minOf { it.y } - half, keep.top) - pad
            val bottom = keep.bottom - top
            return if (side == DockSide.Right) {
                val outer = maxOf(screen.maxOf { it.x } + half, keep.right) + pad
                ArcFrame(
                    side, screen.map { ArcSpot(outer - it.x, it.y - top) }, ArcSpot(outer - cx, cy - top),
                    reach = outer - inner, cover = ArcSpot(outer - keep.left, bottom),
                    placement = OverlayPlacement(Gravity.TOP or Gravity.RIGHT, screenWidth - outer, top),
                )
            } else {
                val outer = minOf(screen.minOf { it.x } - half, keep.left) - pad
                ArcFrame(
                    side, screen.map { ArcSpot(it.x - outer, it.y - top) }, ArcSpot(cx - outer, cy - top),
                    reach = inner - outer, cover = ArcSpot(keep.right - outer, bottom),
                    placement = OverlayPlacement(Gravity.TOP or Gravity.LEFT, outer, top),
                )
            }
        }
    }
}

internal fun CapsuleController.openArc() {
    if (view == null) return
    if (expanded) {
        if (!closing) return
        resetCard()
        refresh()
        if (view == null) return
    }
    if (arcOpen && arcClosing) {
        arcClosing = false
        syncWindowVisibility()
        wake()
        return
    }
    arcFoot = window?.let { IntSize(it.width, it.height) }?.takeIf { it.width > 0 && it.height > 0 }
    if (!layoutArc()) {
        expand()
        return
    }
    arcOpen = true
    arcClosing = false
    wake()
    syncWindowVisibility()
    refreshMiniApps()
}

internal fun CapsuleController.closeArc(instant: Boolean = false) {
    if (!arcOpen) return
    if (instant || animationsOff(context)) {
        arcClosing = true
        arcClosed()
        return
    }
    if (arcClosing) return
    arcClosing = true
    syncWindowVisibility()
    wake()
}

internal fun CapsuleController.arcClosed() {
    if (!arcOpen || !arcClosing) return
    arcOpen = false
    arcClosing = false
    arcFoot = null
    syncWindowVisibility()
    wake()
}

internal fun CapsuleController.layoutArc(): Boolean {
    val v = view ?: return false
    val w = arcWindow ?: return false
    val screen = windowOn?.overlays()?.area() ?: return false
    val a = area() ?: return false
    val items = CapsuleLauncher.items(
        v, statusTitle(v), flags.capsuleSlots(), savedTasks(), canTalk = canTalk(), miniApps = miniAppNames, unseen = model.unseen(),
    )
    val room = room()
    val density = context.resources.displayMetrics.density
    val side = dock.side
    val ball = dp(BALL_DP) / 2
    val cx = if (side == DockSide.Right) a.right - ball else a.left + ball
    val cy = placedY + ball
    val foot = arcFoot ?: IntSize(dp(BALL_DP), dp(BALL_DP))
    val keep = if (side == DockSide.Right) IntRect(a.right - foot.width, placedY, a.right, placedY + foot.height)
        else IntRect(a.left, placedY, a.left + foot.width, placedY + foot.height)
    val bottom = minOf(a.bottom - room, screen.height - screen.gestureBottom)
    val spots = ArcLayout.spots(items.size, side, cx, cy, top = a.top + room, bottom = bottom, density = density)
    val margin = dp(EDGE_MARGIN_DP)
    val inner = if (side == DockSide.Right) screen.insetLeft + margin else screen.width - screen.insetRight - margin
    val half = ceil(ArcLayout.BUTTON_DP * density / 2).toInt()
    val frame = ArcFrame.of(spots, side, cx, cy, screen.width, inner, half, room, keep) ?: return false
    arcItems = items
    arcFrame = frame
    w.place(frame.placement)
    return true
}

internal fun CapsuleController.statusTitle(v: CapsuleView.Shown): String? {
    val goal = statusRun(v)?.run?.goal ?: return null
    return CapsuleLauncher.oneLineTitle(goal)
}

private fun CapsuleController.statusRun(v: CapsuleView.Shown): CardRun? {
    val key = v.runKey ?: return null
    return model.cardRuns().firstOrNull { it.run.key == key }
}

internal fun CapsuleController.savedTasks(): List<RecommendedTask> {
    val app = context.applicationContext as EzerApp
    val store = app.recommendedTasks
    store.ensureLoaded(seed = { ChatCopy.recommendationSeeds() }, retired = { ChatCopy.retiredRecommendationSeeds(app) })
    return store.tasks.value
}

internal suspend fun CapsuleController.launchTarget(): CardView.Chat? {
    CapsuleLauncher.busyTarget(model.cardRuns())?.let { return it }
    val chat = loadIdle()
    idle = chat
    if (!CapsuleLauncher.keepsLaunch(view?.kind)) return null
    return CapsuleLauncher.target(model.cardRuns(), chat)
}

internal fun CapsuleController.onArcItem(item: ArcItem) {
    if (!arcOpen || arcClosing) return
    val slot = (item as? ArcItem.Slot)?.slot
    val saved = slot?.takeIf { it.entry == LaunchEntry.Saved }?.let { s -> savedTasks().firstOrNull { it.id == s.taskId } }
    val toCard = when (slot?.entry) {
        null -> item is ArcItem.Status || item is ArcItem.Result
        LaunchEntry.AskScreen, LaunchEntry.Type, LaunchEntry.NewChat, LaunchEntry.Favorites -> true
        LaunchEntry.Saved -> saved != null && CapsuleLauncher.savedAction(saved) == SavedAction.Fill
        LaunchEntry.Talk, LaunchEntry.VoiceCall, LaunchEntry.Teach, LaunchEntry.OpenEzer, LaunchEntry.MiniApp -> false
    }
    if (toCard) launching = true
    closeArc(instant = toCard)
    when (item) {
        is ArcItem.Status -> launchCard {
            view?.let(::statusRun)?.run?.conversationId?.let { follow = it }
            expand()?.join()
        }
        is ArcItem.Result -> launchCard { showResult(item.conversationId) }
        ArcItem.Settings -> openCapsuleSettings()
        ArcItem.Hide -> actions.hideCapsule()
        is ArcItem.Slot -> when (item.slot.entry) {
            LaunchEntry.AskScreen -> launchCard { launchTarget()?.let { previewScreen(into = it) } }
            LaunchEntry.Talk -> scope.launch { launchTarget()?.let { beginTalk(byTouch = false, into = it) } }
            LaunchEntry.Type -> launchCard { launchTarget()?.let(::typeInto) }
            LaunchEntry.NewChat -> launchCard { typeInto(CardView.Chat(null, fresh = true)) }
            LaunchEntry.Favorites -> launchCard { launchTarget()?.let(::showSaved) }
            LaunchEntry.Saved -> saved?.let { task ->
                if (toCard) launchCard { launchTarget()?.let { pickSaved(task, it) } }
                else scope.launch { launchTarget()?.let { pickSaved(task, it) } }
            }
            LaunchEntry.VoiceCall -> actions.voiceChat()
            LaunchEntry.Teach -> openTeach()
            LaunchEntry.OpenEzer -> open(null)
            LaunchEntry.MiniApp -> openMiniApp(item.slot.taskId)
        }
    }
}

internal fun CapsuleController.onArcItemLong(item: ArcItem) {
    if (!item.isAskScreen()) return
    startAskScreenRegionCapture()
}

internal fun CapsuleController.startAskScreenRegionCapture() {
    if (!arcOpen || arcClosing || capturing) return
    launching = true
    closeArc(instant = true)
    capturing = true
    launchCard {
        try {
            val target = launchTarget() ?: return@launchCard
            runRegionCapture(inputUi, into = target)
        } finally {
            if (capturing) {
                capturing = false
                syncWindowVisibility()
                syncPanelWindow()
            }
        }
    }
}

private fun CapsuleController.openMiniApp(id: String?) {
    if (id == null) return
    MiniAppActivity.open(context, id)
}

internal fun CapsuleController.refreshMiniApps() {
    if (flags.capsuleSlots().none { it.entry == LaunchEntry.MiniApp }) return
    scope.launch {
        val names = withContext(Dispatchers.IO) {
            runCatching { MiniApps.get(context).store.list().associate { it.id to it.name } }.getOrNull()
        } ?: return@launch
        if (names == miniAppNames) return@launch
        miniAppNames = names
        if (arcOpen && !arcClosing) layoutArc()
    }
}

private fun CapsuleController.launchCard(block: suspend () -> Unit) {
    launchJob?.cancel()
    launching = true
    syncWindowVisibility()
    val job = scope.launch(start = CoroutineStart.LAZY) {
        try {
            block()
        } finally {
            if (launchJob === coroutineContext[Job]) {
                launchJob = null
                if (!expanded) endLaunch()
            }
        }
    }
    launchJob = job
    job.start()
}

internal fun CapsuleController.endLaunch() {
    if (!launching) return
    launching = false
    syncWindowVisibility()
}

internal fun CapsuleController.typeInto(chat: CardView.Chat) {
    if (view == null) return
    pinned = chat
    open()
    refresh()
    if (card?.let(CapsuleCards::input) != null) openInput()
}

internal fun CapsuleController.showResult(conversationId: String) {
    if (view == null) return
    pinned = CardView.Chat(conversationId)
    open()
    refresh()
}

internal fun CapsuleController.showSaved(chat: CardView.Chat) {
    if (view == null) return
    savedTasks()
    pinned = chat
    savedList = true
    open()
    refresh()
}

internal fun CapsuleController.pickSaved(task: RecommendedTask, chat: CardView.Chat) {
    if (view == null) return
    when (CapsuleLauncher.savedAction(task)) {
        SavedAction.Send -> sendSaved(chat, task.prompt, task.title)
        SavedAction.Fill -> {
            savedList = false
            pinned = chat
            savedFill = SavedFill(task)
            open()
            refresh()
            if (expanded && savedFill != null) openInput()
        }
    }
}

internal fun CapsuleController.sendFill() {
    val fill = savedFill ?: return
    val chat = pinned ?: return
    val text = fill.text ?: return
    sendSaved(chat, text, fill.task.title)
}

private fun CapsuleController.sendSaved(chat: CardView.Chat, text: String, title: String) {
    if (sendBlocked()) return
    collapse()
    submit(chat, CardInputKind.Start, text, chat.target)
    showNote(CapsuleVoice.sent(CardInputKind.Start, title), CapsuleKind.Done, opensEzer = false, NOTE_SENT_MS)
    refresh()
}
