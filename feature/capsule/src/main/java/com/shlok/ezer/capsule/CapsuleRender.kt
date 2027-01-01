package com.shlok.ezer.capsule

import com.shlok.ezer.diag.EzerLog
import android.view.Gravity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.shlok.ezer.cap.phone.a11y.OverlayPlacement
import com.shlok.ezer.cap.phone.a11y.OverlayWindow
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.capsule.CapsuleController.Snapshot
import com.shlok.ezer.capsule.CapsuleController.Companion.TAG

internal fun CapsuleController.render(s: Snapshot): Unit = com.shlok.ezer.diag.traceSection("Ezer:Capsule.render") {
    last = s
    val service = s.service
    if (windowOn != null && windowOn !== service) {
        regionSession.end()
        talk.abort()
        window = null
        cardWindow = null
        panelWindow = null
        arcWindow = null
        arcOpen = false
        arcClosing = false
        arcFoot = null
        windowOn = null
    }
    val inputs = CapsuleInputs(
        s.runs, s.mode, s.ezerInForeground, screenInteractive = !s.locked,
        serviceAvailable = service != null && service !== failedOn, cardOpen = expanded, kept = s.kept, fullscreen = s.fullscreen,
        notices = s.notices, viewing = s.viewing,
    )
    val shown = model.update(inputs, System.currentTimeMillis()) as? CapsuleView.Shown
    schedule(model.nextChangeAt)
    if (shown == null || service == null) {
        val suppressed = s.mode == CapsuleMode.Off || service == null || service === failedOn ||
            s.fullscreen || s.ezerInForeground || s.locked
        hide(clearLastLook = s.mode == CapsuleMode.Off || !suppressed)
        return
    }
    if (shown.kind == CapsuleKind.HandedOver) resetCard()
    view = shown
    if (CapsuleLauncher.closesOnChange(arcOpen, shown.kind)) closeArc(instant = true)
    val runs = model.cardRuns()
    val before = card
    if (shown.kind.needsYou && !writing()) {
        pinned = null
        savedList = false
        savedFill = null
    }
    card = when {
        !expanded -> null
        pinned != null -> pinned
        before != null && writing() && runs.none { it.run.conversationId == follow } -> CapsuleCards.held(before, runs)
        else -> CapsuleCards.of(runs, follow, idle, s.kept)
    }
    card?.let { showDraftOf(CapsuleCards.conversationOf(it)) }
    if (!savedList && savedFill == null) (card as? CardView.Chat)?.let(CapsuleCards::conversationOf)?.let(model::viewed)
    if (expanded && card == null) resetCard()
    taskList = cardTasks(runs, card)
    updateThread(card as? CardView.Chat, s.runs)
    if (inputUi.open && card?.let(CapsuleCards::input) == null) closeInput()
    val detail = card as? CardView.Detail
    val keptCard = card as? CardView.Kept
    if (keptCard != null) watchKept(keptCard.page.id)
    else watchPreview(detail?.takeIf { CapsuleCards.showsScreen(it.content) }?.run?.run?.key)
    val nowLook = CapsuleLook.of(shown)
    val previousLook = look
    val wakeOnShow = CapsuleEdge.shouldWake(
        hideAtEdge = s.hideAtEdge,
        visible = previousLook != null,
        previous = previousLook ?: lastLook,
        current = nowLook,
    )
    look = nowLook
    if (wakeOnShow) wake() else fade()
    val w = window ?: openWindows(service)
    if (w == null) {
        fadeJob?.cancel()
        look = null
        lastActive = 0L
        edgeHidden = false
        view = null
        card = null
        _showing.value = false
        return
    }
    lastLook = nowLook
    applyDrag()
    place()
    if (arcOpen && !arcClosing) layoutArc()
    _showing.value = true
}

internal fun CapsuleController.openWindows(service: ScreenAccessibility): OverlayWindow? {
    val overlays = service.overlays()
    val panel = overlays.open(OverlayPlacement(Gravity.TOP or Gravity.LEFT), touchable = false) { VoicePanelOverlay() }
    val ball = overlays.open(OverlayPlacement(Gravity.TOP or Gravity.RIGHT), onOutside = ::outside, allowOffscreen = true) { CapsuleOverlay() }
    val cardW = ball?.let { overlays.open(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL), ::outside) { CardOverlay() } }
    val arcW = cardW?.let { overlays.open(OverlayPlacement(Gravity.TOP or Gravity.LEFT), ::closeArc) { ArcOverlay() } }
    if (ball == null || cardW == null || arcW == null) {
        ball?.close()
        cardW?.close()
        panel?.close()
        failedOn = service
        EzerLog.w(TAG, "capsule overlay unavailable, falling back to notifications")
        return null
    }
    window = ball
    cardWindow = cardW
    arcWindow = arcW
    panelWindow = panel
    windowOn = service
    syncWindowVisibility()
    syncPanelWindow()
    for (it in listOf(ball, cardW)) it.onResize(::place)
    ball.onTouch {
        // Replacing the half-circle on ACTION_DOWN would turn the same touch into a full-ball click.
        if (!edgeHidden) wake()
    }
    cardW.onTouch { wake() }
    cardW.onBack(::back)
    watchIme(service)
    return ball
}

internal fun CapsuleController.refresh() {
    last?.let(::render)
}

internal fun CapsuleController.forget(id: String) {
    model.forget(id)
    if (follow == id) follow = null
    drafts.forget(id)
    if (idle?.conversationId == id) idle = if (expanded) CardView.Chat(null) else null
    if (pinned?.conversationId == id) pinned = CardView.Chat(null)
    refresh()
}

internal fun CapsuleController.hide(clearLastLook: Boolean = false) {
    regionSession.end()
    snap?.cancel()
    fadeJob?.cancel()
    look = null
    if (clearLastLook) lastLook = null
    lastActive = 0L
    imeJob?.cancel()
    imeJob = null
    imeTop = null
    cardImeTop = null
    dragging = false
    tucking = false
    tuckJob?.cancel()
    tuckPending = false
    revealInstant = false
    edgeHidden = false
    talk.abort()
    talkIdle = null
    talkInto = null
    talkFor = null
    noteJob?.cancel()
    note = null
    window?.close()
    window = null
    cardWindow?.close()
    cardWindow = null
    panelWindow?.close()
    panelWindow = null
    arcWindow?.close()
    arcWindow = null
    launchJob?.cancel()
    launchJob = null
    arcOpen = false
    arcClosing = false
    arcFoot = null
    windowOn = null
    view = null
    resetCard()
    card = null
    _showing.value = false
}

internal fun CapsuleController.resetCard() {
    expanded = false
    closing = false
    cardOut = false
    launching = false
    syncWindowVisibility()
    follow = null
    pinned = null
    savedList = false
    savedFill = null
    zoomed = false
    cardHandle = null
    closeInput()
    inputUi = inputUi.collapsed()
    drafts.cardClosed()
    watchPreview(null)
    updateThread(null, emptyList())
}

/** The card must not change under the user's fingers. */
private fun CapsuleController.writing(): Boolean = card != null && !closing && (inputUi.open || inputUi.canSend || capturing || savedFill != null)

private fun CapsuleController.showDraftOf(conversationId: String?) {
    if (conversationId == drafts.owner) return
    closeInput()
    inputUi = drafts.moveTo(conversationId, inputUi)
}

internal fun CapsuleController.syncWindowVisibility() {
    val visible = capsuleWindowVisibility(expanded, cardOut, closing, arcOpen, arcClosing, launching)
    window?.setVisible(visible.capsule)
    cardWindow?.setVisible(visible.card)
    arcWindow?.setVisible(arcOpen)
}

internal fun CapsuleController.syncPanelWindow() {
    val w = panelWindow ?: return
    w.setTouchable(talkCancellable())
    if (talk.active) {
        w.setFullScreen(true)
        w.setVisible(true)
    } else {
        w.setVisible(false)
        w.setFullScreen(false)
    }
}
