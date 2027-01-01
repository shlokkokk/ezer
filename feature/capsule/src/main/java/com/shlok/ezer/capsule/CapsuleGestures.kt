package com.shlok.ezer.capsule

import com.shlok.ezer.diag.EzerLog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import com.shlok.ezer.task.TaskRun
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.ui.theme.animationsOff
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.shlok.ezer.capsule.CapsuleController.Companion.TAG

internal fun CapsuleController.tapCapsule() {
    val n = note
    clearNote()
    if (n != null) {
        if (n.opensEzer) open(null)
        return
    }
    if (capturing || launching) return
    val v = view ?: return
    if (talk.active && !talk.byTouch && !talk.released) {
        toggleTalk()
        return
    }
    when {
        arcOpen && !arcClosing -> closeArc()
        CapsuleLauncher.opensArc(v.kind) -> openArc()
        else -> expand()
    }
}

internal fun CapsuleController.expand(): Job? {
    val v = view ?: return null
    pinned = null
    savedList = false
    savedFill = null
    if (v.kind == CapsuleKind.Notice) {
        return scope.launch {
            com.shlok.ezer.contracts.NoticeHintAccess.of(context).openTalk()
            idle = loadIdle()
            open()
            refresh()
        }
    }
    if (v.kind == CapsuleKind.Idle) return openIdle()
    open()
    refresh()
    scope.launch {
        val fresh = loadIdle()
        if (fresh != idle) {
            idle = fresh
            refresh()
        }
    }
    return null
}

internal fun CapsuleController.open() {
    if (arcOpen) closeArc(instant = true)
    if (!expanded) anchorY = placedY + (window?.height ?: 0) / 2
    expanded = true
    closing = false
    syncWindowVisibility()
}

internal fun CapsuleController.open(conversationId: String?) {
    runCatching { context.startActivity(TaskService.openAppIntent(context, conversationId)) }
        .onFailure { EzerLog.w(TAG, "could not open Ezer from capsule", it) }
}

internal fun CapsuleController.openTeach(hint: String? = null) {
    val intent = TaskService.openAppIntent(context).putExtra(com.shlok.ezer.contracts.AppIntentExtras.EXTRA_OPEN_TEACH, true)
    if (hint != null) intent.putExtra(com.shlok.ezer.contracts.AppIntentExtras.EXTRA_TEACH_GOAL, hint)
    runCatching { context.startActivity(intent) }.onFailure { EzerLog.w(TAG, "could not open teaching from capsule", it) }
}

internal fun CapsuleController.openCapsuleSettings() {
    val intent = TaskService.openAppIntent(context).putExtra(com.shlok.ezer.contracts.AppIntentExtras.EXTRA_OPEN_CAPSULE_SETTINGS, true)
    runCatching { context.startActivity(intent) }.onFailure { EzerLog.w(TAG, "could not open capsule settings from capsule", it) }
}

internal fun CapsuleController.outside() {
    val v = view
    when {
        zoomed -> zoom(false)
        expanded -> collapse()
        v != null && style != CapsuleStyle.DynamicIsland && CapsuleEdge.shouldTuckOnOutside(
            hideAtEdge = last?.hideAtEdge == true,
            edgeHidden = edgeHidden,
            kind = v.kind,
            pill = v.pill,
            needs = v.needCount,
            expanded = expanded,
            arcOpen = arcOpen,
            dragging = dragging,
            talking = talk.active,
            note = note != null,
        ) -> tuckAtEdge()
    }
}

internal fun CapsuleController.tuckAtEdge() {
    lastActive = 0L
    fade()
}

internal fun CapsuleController.freshChat(fresh: Boolean) {
    val from = card as? CardView.Chat
    idle = idle?.copy(fresh = fresh)
    pinned = pinned?.copy(fresh = fresh)
    if (from != null && from.target == drafts.owner) {
        val to = from.copy(fresh = fresh)
        drafts.carryTo(to.target)
        card = to
    }
    refresh()
}

internal fun CapsuleController.collapse() {
    if (capturing || !expanded) return
    closeInput()
    if (closing) return
    if (animationsOff(context) || card == null) {
        resetCard()
        refresh()
        return
    }
    closing = true
    syncWindowVisibility()
}

internal fun CapsuleController.closed() {
    if (!closing) return
    resetCard()
    refresh()
}

internal fun CapsuleController.cardOrigin(size: Size): TransformOrigin {
    val y = if (size.height > 0f) ((anchorY - cardTop) / size.height).coerceIn(0f, 1f) else 0f
    return TransformOrigin(if (dock.side == DockSide.Right) 1f else 0f, y)
}

internal fun CapsuleController.runFor(key: String): TaskRun? = tasks.runs.value.firstOrNull { it.key == key }
