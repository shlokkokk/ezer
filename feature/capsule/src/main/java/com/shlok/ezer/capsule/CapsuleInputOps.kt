package com.shlok.ezer.capsule

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.shlok.ezer.cap.phone.a11y.MainScreenCapture
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.cap.phone.a11y.awaitOverlaysGone
import com.shlok.ezer.capsule.CapsuleController.Companion.IME_GONE_MS
import com.shlok.ezer.capsule.CapsuleController.Companion.IME_POLL_MS
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.FollowUpMode
import com.shlok.ezer.chat.UserScreenSend
import com.shlok.ezer.core.engine.screen.user.CapturedScreen
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage
import com.shlok.ezer.i18n.ScreenCopy
import com.shlok.ezer.platform.AppLabels
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.ui.components.screenThumbnail
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun CapsuleController.openInput() {
    if (inputUi.open) return
    cardWindow?.setFocusable(true)
    inputUi = inputUi.copy(open = true)
}

internal fun CapsuleController.closeInput() {
    if (!inputUi.open) return
    inputUi = inputUi.copy(open = false)
    cardWindow?.setFocusable(false)
}

internal fun CapsuleController.back() {
    when {
        savedFill != null && expanded -> collapse()
        inputUi.open -> closeInput()
        zoomed -> zoom(false)
        expanded -> collapse()
    }
}

internal fun CapsuleController.zoom(on: Boolean) {
    zoomed = on
    applyDrag()
}

internal fun CapsuleController.send() {
    if (sendBlocked()) return
    val text = inputUi.draft.trim()
    val shot = inputUi.screen?.shot
    val c = card ?: return
    val kind = CapsuleCards.input(c)?.kind ?: return
    if (text.isEmpty() && shot == null) return
    val mode = inputUi.followUpMode
    inputUi = CardInputUi()
    cardWindow?.setFocusable(false)
    if (shot != null) deliver(c, kind, shot, text, mode) else submit(c, kind, text, CapsuleCards.conversationOf(c), mode)
    refresh()
}

internal fun CapsuleController.sendBlocked(): Boolean {
    if (com.shlok.ezer.contracts.TeachBlockOwner.ofOrNull(context)?.teachingBlocksTasks() == true) {
        android.widget.Toast.makeText(context, S.taskEngine.teachBlockedTask, android.widget.Toast.LENGTH_LONG).show()
        return true
    }
    return false
}

internal fun CapsuleController.submit(c: CardView, kind: CardInputKind, text: String, conversationId: String?, mode: FollowUpMode = FollowUpMode.Steer) {
    val run = when (c) {
        is CardView.Detail -> c.run.run
        is CardView.Chat -> c.run?.run
        is CardView.Kept -> null
    }
    when (kind) {
        CardInputKind.Steer -> run?.let {
            if (mode == FollowUpMode.Queue) {
                TaskService.enqueueFollowUp(context, it.conversationId, UUID.randomUUID().toString(), text)
            } else {
                TaskService.start(context, text, it.conversationId, messageId = UUID.randomUUID().toString())
            }
        }
        CardInputKind.Answer -> run?.let { TaskService.answer(context, text, it.key) }
        CardInputKind.Continue -> run?.let { startIn(it.conversationId, text) }
        CardInputKind.Start -> {
            startIn(conversationId ?: ConversationStore.shared(context).newConversation(), text)
            pinned = null
        }
    }
}

internal fun CapsuleController.deliver(c: CardView, kind: CardInputKind, shot: CapturedScreen, words: String, mode: FollowUpMode = FollowUpMode.Steer) =
    UserScreenSend.send(
        context, scope, shot, words,
        conversationId = { CapsuleCards.conversationOf(c) ?: ConversationStore.shared(context).newConversation() },
        onExpired = { inputUi = inputUi.copy(screen = null) },
    ) { text, conversationId ->
        submit(c, kind, text, conversationId, mode)
        refresh()
    }

internal fun CapsuleController.previewScreen(into: CardView.Chat? = null) {
    val v = view ?: return
    if (capturing) return
    scope.launch {
        if (into == null && (v.kind == CapsuleKind.Idle || v.kind == CapsuleKind.Notice)) idle = loadIdle()
        val target = into ?: CapsuleCards.of(model.cardRuns(), follow, idle)
        val kind = target?.let(CapsuleCards::input)?.kind
        if (target == null || kind == null) {
            expand()
            return@launch
        }
        if (into != null) pinned = into else CapsuleCards.conversationOf(target)?.let { follow = it }
        open()
        refresh()
        val owner = drafts.owner
        val shot = captureScreen() ?: return@launch
        val thumb = withContext(Dispatchers.Default) { shot.jpeg?.let(::screenThumbnail) }
        if (expanded && drafts.owner == owner) inputUi = inputUi.copy(screen = PendingScreen(shot, thumb))
    }
}

internal fun CapsuleController.captureForCard() {
    if (capturing) return
    scope.launch {
        val owner = drafts.owner
        val shot = captureScreen() ?: return@launch
        val thumb = withContext(Dispatchers.Default) { shot.jpeg?.let(::screenThumbnail) }
        if (expanded && drafts.owner == owner) inputUi = inputUi.copy(screen = PendingScreen(shot, thumb))
    }
}

internal suspend fun CapsuleController.takeFreshShot(keepHidden: Boolean): FreshShot? {
    val service = windowOn ?: return null
    if (window == null || cardWindow == null) return null
    if (inputUi.open) {
        closeInput()
        withTimeoutOrNull(IME_GONE_MS) { while (imeTop != null) delay(IME_POLL_MS) }
    }
    val store = com.shlok.ezer.settings.AppAccessStore.of(context)
    val strict = store.current().blocked.isNotEmpty()
    val sources = MainScreenCapture.sourcePackages(service, strict) ?: return null
    if (context.packageName in sources) return null
    for (pkg in sources) {
        if (!store.current().canShare(pkg) && !com.shlok.ezer.cap.phone.a11y.requestScreenShare(service, store, pkg, appLabel(pkg))) return null
    }
    val conceal = service.overlays().conceal()
    var keep = false
    try {
        awaitOverlaysGone(listOf(arcWindow, window, cardWindow, panelWindow))
        service.overlays().awaitFrames()
        fun changed() = strict && (MainScreenCapture.sourcePackages(service, true) != sources || sources.any { !store.current().canShare(it) })
        if (changed()) return null
        val (shot, read) = MainScreenCapture.shoot(service)
        if (changed()) {
            (shot as? ScreenAccessibility.MainShot.Ok)?.bitmap?.recycle()
            return null
        }
        val result = FreshShot(sources, service.overlays().area(), shot, read, if (keepHidden) conceal else null)
        keep = keepHidden
        return result
    } finally {
        if (!keep) conceal.restore()
    }
}

internal suspend fun CapsuleController.captureScreen(): CapturedScreen? {
    val service = windowOn ?: return null
    capturing = true
    try {
        val fresh = takeFreshShot(keepHidden = false) ?: return null
        flash++
        wake()
        val area = fresh.area
        val r = MainScreenCapture.build(service, fresh.shot, fresh.read, area.insetTop, area.insetBottom) { AppLabels.label(context, it) }
        val store = com.shlok.ezer.settings.AppAccessStore.of(context)
        if (store.current().blocked.isNotEmpty() &&
            (fresh.sources.any { !store.current().canShare(it) } || MainScreenCapture.sourcePackages(service, true) != fresh.sources)) return null
        val captured = (r as? MainScreenCapture.Result.Captured)?.shot ?: return null
        return CapturedScreen(captured.jpeg, captured.screen, fresh.sources)
    } finally {
        capturing = false
        syncWindowVisibility()
        syncPanelWindow()
    }
}

internal class FreshShot(
    val sources: Set<String>,
    val area: com.shlok.ezer.cap.phone.a11y.OverlayArea,
    val shot: ScreenAccessibility.MainShot,
    val read: com.shlok.ezer.cap.phone.a11y.ScreenRead?,
    val conceal: com.shlok.ezer.cap.phone.a11y.OverlayConceal?,
)

internal fun CapsuleController.startIn(conversationId: String, text: String) {
    TaskService.start(context, text, conversationId)
    follow = conversationId
    CapsuleIdle.started(ConversationStore.shared(context), conversationId)
    idle = idle?.let { CardView.Chat(conversationId, title = if (it.target == conversationId) it.title else ScreenCopy.plain(text)) }
}
