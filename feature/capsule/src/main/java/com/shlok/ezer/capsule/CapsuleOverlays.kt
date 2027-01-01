package com.shlok.ezer.capsule

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.TransformOrigin
import com.shlok.ezer.platform.AppLabels
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.i18n.elapsedClock
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.animationsOff
import androidx.compose.runtime.produceState
import com.shlok.ezer.chat.approvalMode
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.i18n.ApprovalCopy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.capsule
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.taskEngine

@Composable
internal fun CapsuleController.CardOverlay() {
    val c = card ?: return
    EzerTheme(appearance = com.shlok.ezer.settings.rememberAppearance(), reduceMotion = animationsOff(context)) {
        val scale = last?.cardScale ?: CapsuleCardScale.DEFAULT
        CompositionLocalProvider(
            LocalDensity provides LocalDensity.current.zoomed(scale.factor),
            LocalCapsuleCardScale provides scale,
            com.shlok.ezer.ui.theme.LocalLogoVersion provides com.shlok.ezer.settings.rememberLogoVersion(),
        ) {
            val height = if (cardHeight > 0) with(LocalDensity.current) { cardHeight.toDp() } else Dp.Unspecified
            OverlayMotion(open = !closing, origin = ::cardOrigin, onClosed = ::closed, onOpened = {
                cardOut = true
                launching = false
                syncWindowVisibility()
            }) {
                val fill = savedFill
                if (fill != null) {
                    FillCard(
                        fill, focusable = inputUi.open, onValue = { i, text -> savedFill = savedFill?.with(i, text) },
                        onFocus = ::openInput, onSend = ::sendFill, onClose = ::collapse, height = height,
                    )
                } else if (savedList) {
                    val tasks by com.shlok.ezer.settings.RecommendedTaskStore.of(context).tasks.collectAsState()
                    SavedCard(
                        tasks, onPick = { task -> pinned?.let { pickSaved(task, it) } },
                        onManage = {
                            open(null)
                            collapse()
                        },
                        onClose = ::collapse, height = height,
                    )
                } else CapsuleCard(
                    c, preview, zoomed, actions, { elapsed(it) }, input = inputUi, thread = thread, height = height, onHandle = ::onHandle,
                    queuedCount = CapsuleCards.conversationOf(c)?.let { id ->
                        followUps.count { it.conversationId == id && !it.claimed && it.source == com.shlok.ezer.contracts.QueuedSource.Explicit }
                    } ?: 0,
                    onQueued = { CapsuleCards.conversationOf(c)?.let(::open) },
                    switched = CapsuleCards.conversationOf(c)?.let { switches[it]?.lastOrNull() },
                    asks = asks(c), tasks = taskList,
                )
            }
        }
    }
}

/** Shown while a task runs, and only when it is not Balanced. */
@Composable
private fun CapsuleController.asks(card: CardView): String? {
    val run = when (card) {
        is CardView.Detail -> card.run
        is CardView.Chat -> card.run
        else -> null
    }?.takeIf { it.kind.active } ?: return null
    val id = run.run.conversationId
    val mode by produceState<ApprovalMode?>(null, id, run.run.runId, run.kind) { value = withContext(Dispatchers.IO) { approvalMode(context, id) } }
    return mode?.takeIf { it != ApprovalMode.Balanced }?.let(ApprovalCopy::name)
}

@Composable
internal fun CapsuleController.VoicePanelOverlay() {
    if (!talk.active) return
    val a = windowOn?.overlays()?.area()
    val top = placedY + room()
    // A hidden window has no height yet.
    val bottom = placedY + maxOf(window?.height ?: 0, dp(CapsuleController.BALL_DP)) - room()
    EzerTheme(appearance = com.shlok.ezer.settings.rememberAppearance(), reduceMotion = animationsOff(context)) {
        CapsuleVoicePanel(
            talk, top, bottom.coerceAtLeast(top), a?.insetTop ?: 0, a?.insetBottom ?: 0, tapSends = talkInto != null,
            onCancel = if (talkInto != null) ::cancelTalk else null, onSend = ::toggleTalk,
        )
    }
}

@Composable
internal fun CapsuleController.CapsuleOverlay() {
    val shown = view ?: return
    if (card != null && cardOut && !closing) return
    if (arcOpen && !arcClosing) return
    if (launching) return
    val n = note
    val v = if (n == null || shown.kind == CapsuleKind.HandedOver) shown
        else shown.copy(kind = n.kind, text = n.text, detail = null, count = 0, needCount = 0, pill = true, widthEpoch = -n.id)
    if (edgeHidden && style != CapsuleStyle.DynamicIsland) {
        EzerTheme(appearance = com.shlok.ezer.settings.rememberAppearance(), reduceMotion = animationsOff(context)) {
            Box(
                Modifier.size(CapsuleController.BALL_DP.dp),
                contentAlignment = if (dock.side == DockSide.Right) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                CapsuleEdgeContent(dock.side, alpha) {
                    wake()
                    place()
                }
            }
        }
        return
    }
    val talking = talk.active && !talk.released
    CompositionLocalProvider(
        com.shlok.ezer.ui.theme.LocalLogoVersion provides com.shlok.ezer.settings.rememberLogoVersion(),
    ) {
        EzerTheme(appearance = com.shlok.ezer.settings.rememberAppearance(), reduceMotion = animationsOff(context)) {
            OverlayMotion(open = !tucking && !tuckPending, origin = { TransformOrigin(if (dock.side == DockSide.Right) 1f else 0f, 0.5f) },
                onClosed = { finishTuck() }, instant = revealInstant) {
                CapsuleContent(
                    v,
                    onTap = ::tapCapsule,
                    onSendScreen = ::previewScreen,
                    flash = flash,
                    onStop = { v.runKey?.let { TaskService.cancel(context, it) } },
                    onHandBack = { v.runKey?.let { TaskService.handBack(context, runKey = it) } },
                    side = dock.side,
                    island = style == CapsuleStyle.DynamicIsland,
                    tapLabel = CapsuleLauncher.tapLabel(v.kind, noteOpensEzer = n?.opensEzer == true),
                    onSwapSide = if (v.kind == CapsuleKind.HandedOver || style == CapsuleStyle.DynamicIsland) null else ::swapSide,
                    alpha = alpha,
                    holding = talking && talk.byTouch,
                    onTalk = if (canTalk()) ::toggleTalk else null,
                    talkLabel = (if (talking && !talk.byTouch) S.capsule.voiceSend else S.capsule.voiceTalk),
                )
            }
        }
    }
}

@Composable
internal fun CapsuleController.elapsed(startedAt: Long?): String? {
    if (startedAt == null) return null
    val now by produceState(System.currentTimeMillis(), startedAt) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000L - value % 1_000L)
        }
    }
    return elapsedClock(now - startedAt)
}

internal fun CapsuleController.appLabel(pkg: String): String = AppLabels.label(context, pkg)

internal fun CapsuleController.reasonLabel(reason: String): String? = when (reason) {
    "captcha" -> S.device.takeoverReasonCaptcha
    "login" -> S.device.takeoverReasonLogin
    "access_blocked" -> S.taskEngine.takeoverReasonAccessBlocked
    "payment" -> S.device.takeoverReasonPayment
    else -> null
}
