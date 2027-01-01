package com.shlok.ezer.capsule

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.chat.FollowUpMode
import com.shlok.ezer.core.engine.model.ModelSwitch
import com.shlok.ezer.core.engine.screen.user.CapturedScreen
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.capsule
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.ui.components.BackupNotice
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.HoldToTalk
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull

internal val CardShape = RoundedCornerShape(22.dp)
internal val ScreenShape = RoundedCornerShape(14.dp)
internal val BubbleShape = RoundedCornerShape(16.dp, 16.dp, 5.dp, 16.dp)
internal val ScreenWidth = 104.dp
internal val ZoomWidth = 300.dp
internal val Title = EzerType.Value.copy(fontWeight = FontWeight.SemiBold)
internal val Sub = EzerType.Hint
internal val Body = EzerType.Caption.copy(lineHeight = 20.sp)
internal val Strong = Body.copy(fontWeight = FontWeight.SemiBold)
internal val Step = EzerType.Caption

object CardCopy {
    val STOP: String get() = S.taskEngine.chatStop
    val TAKE_OVER: String get() = S.taskEngine.actionTakeOver
    val RESUME: String get() = S.taskEngine.chatContinue
    val APPROVE_ONCE_ONLY: String get() = S.capsule.cardApproveOnce
    val APPROVE_FOR_TASK: String get() = S.taskEngine.confirmAllowTask
    val DECLINE: String get() = S.taskEngine.actionDecline
    val SEE_PROCESS: String get() = S.capsule.cardSeeProcess
    val BACK_TO_EZER: String get() = S.capsule.cardBackToEzer
    val SEND: String get() = S.platform.chatSend
    val NEW_CHAT: String get() = S.design.chatNew
    val CONTINUE_LAST: String get() = S.capsule.cardContinueLast
    val COLLAPSE: String get() = S.design.collapse
    val SCREEN: String get() = S.capsule.cardScreen
    val SCREEN_LABEL: String get() = S.capsule.cardScreenLabel
    val ZOOMED: String get() = S.capsule.cardZoomed
    val ZOOM_HINT: String get() = S.capsule.cardZoomHint
    val HIDE_CAPSULE: String get() = S.capsule.hide

    
    
    fun hiddenHint(tile: Boolean = false): String =
        if (tile) S.capsule.hiddenHintTile(settings = S.design.settingsTitle, page = S.design.capsuleSettingsTitle, tile = S.capsule.tileLabel)
        else S.capsule.hiddenHint(settings = S.design.settingsTitle, page = S.design.capsuleSettingsTitle)
}

interface CardActions {
    fun collapse()
    fun stop(runKey: String)
    fun takeOver(runKey: String)
    fun resume(runKey: String)
    fun answer(runKey: String, text: String)
    fun approve(runKey: String, requestKey: Int)
    
    fun approveForTask(runKey: String, requestKey: Int) = approve(runKey, requestKey)
    fun decline(runKey: String, requestKey: Int)
    fun openEzer(conversationId: String)
    fun zoom(on: Boolean)
    
    fun openInput()
    fun draft(text: String)
    
    fun send()
    
    fun freshChat(fresh: Boolean)
    
    fun loadEarlier()
    
    fun captureScreen()
    
    fun captureRegion() {}
    
    fun dropScreen()
    
    fun closeKeptPage() {}
    
    fun hideCapsule() {}
    
    fun teach() {}
    
    fun voiceChat() {}
    
    fun setFollowUpMode(mode: FollowUpMode) {}

    fun showTask(conversationId: String) {}
}

data class PendingScreen(val shot: CapturedScreen, val thumb: ImageBitmap?)

data class CardInputUi(val open: Boolean = false, val draft: String = "", val screen: PendingScreen? = null,
    
    val followUpMode: FollowUpMode = FollowUpMode.Steer) {
    
    val canSend: Boolean get() = draft.isNotBlank() || screen != null

    
    fun collapsed(): CardInputUi = CardInputUi(draft = draft)

    
    fun withSpoken(text: String): CardInputUi = copy(draft = HoldToTalk.join(draft, text))
}

@Composable
fun CapsuleCard(
    card: CardView,
    preview: Bitmap?,
    zoomed: Boolean,
    actions: CardActions,
    elapsed: @Composable (Long?) -> String?,
    modifier: Modifier = Modifier,
    input: CardInputUi = CardInputUi(),
    thread: ChatThread? = null,
    height: Dp = Dp.Unspecified,
    onHandle: (Rect) -> Unit = {},
    
    queuedCount: Int = 0,
    onQueued: (() -> Unit)? = null,
    /** The model that failed and the one that is trying now, of the task on this card. */
    switched: ModelSwitch? = null,
    /** How often Ezer asks in this task, when that is not the usual way. */
    asks: String? = null,
    /** The other tasks, to look at them without leaving the card. */
    tasks: List<CardTask> = emptyList(),
) {
    val times: @Composable (Long?) -> String? = { start -> listOfNotNull(elapsed(start), asks).joinToString(" · ").ifEmpty { null } }
    val field = CapsuleCards.input(card)
    val stopKey = CapsuleCards.stopKey(card)
    val h = if (height == Dp.Unspecified) (LocalConfiguration.current.screenHeightDp * CardDocking.SHARE).dp else height
    val report by rememberUpdatedState(onHandle)
    val handle = Modifier.testTag("capsule-header").onGloballyPositioned { c ->
        val b = c.boundsInWindow()
        report(Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt()))
    }
    val switch: @Composable () -> Unit = { TaskSwitch(tasks, actions::showTask) }
    val inputRow: @Composable () -> Unit = {
        BackupNotice(switched?.let { it.failed to it.next }, onCancel = { switched?.stop() }, Modifier.padding(top = 10.dp))
        field?.let { InputRow(it, input, actions, stop = stopKey?.let { k -> { actions.stop(k) } }) }
    }
    Box(modifier.padding(CapsuleShadowRoom)) {
        when {
            zoomed && preview != null -> Zoomed(preview, actions)
            card is CardView.Detail -> Detail(card, preview, actions, times, h, handle, inputRow, queuedCount, onQueued, switch)
            card is CardView.Chat -> ChatCard(card, thread, actions, times, h, handle, inputRow, queuedCount, onQueued, switch)
            card is CardView.Kept -> KeptCard(card, preview, actions, h, handle)
        }
    }
}

@Composable
fun OverlayMotion(
    open: Boolean, origin: (Size) -> TransformOrigin, onClosed: () -> Unit, onOpened: () -> Unit = {},
    
    instant: Boolean = false,
    content: @Composable () -> Unit,
) {
    val still = EzerTheme.reduceMotion || instant
    val shown = remember { Animatable(if (still) 1f else 0f) }
    val closed by rememberUpdatedState(onClosed)
    val opened by rememberUpdatedState(onOpened)
    val from by rememberUpdatedState(origin)
    LaunchedEffect(open, still) {
        if (open) {
            if (still) {
                shown.snapTo(1f)
                opened()
            } else {
                var openedCalled = false
                var finished = false
                runOverlayOpen(still) {
                    if (shown.value == 0f) repeat(SETTLE_FRAMES) { withFrameNanos { } }
                    openedCalled = true
                    opened()
                    shown.animateTo(1f, tween(CARD_IN_MS, easing = EzerMotion.Decelerate))
                    finished = true
                }
                if (!finished) shown.snapTo(1f)
                if (!openedCalled) opened()
            }
        } else {
            runOverlayClose(still) {
                shown.animateTo(0f, tween(CARD_OUT_MS, easing = FastOutLinearInEasing))
                withFrameNanos { }
            }
            if (!still) shown.snapTo(0f)
            closed()
        }
    }
    Box(
        Modifier.graphicsLayer {
            val v = shown.value
            val scale = CARD_FROM_SCALE + (1f - CARD_FROM_SCALE) * v
            scaleX = scale
            scaleY = scale
            alpha = (v * 2f).coerceAtMost(1f)
            transformOrigin = from(size)
        },
    ) { content() }
}

internal suspend fun runOverlayClose(reduceMotion: Boolean, animate: suspend () -> Unit) {
    if (reduceMotion) return
    val scale = currentCoroutineContext()[MotionDurationScale]?.scaleFactor
        ?.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(10f) ?: 1f
    withTimeoutOrNull((CARD_OUT_MS * scale).toLong() + CLOSE_GRACE_MS) { animate() }
}

internal suspend fun runOverlayOpen(reduceMotion: Boolean, animate: suspend () -> Unit) {
    if (reduceMotion) return
    val scale = currentCoroutineContext()[MotionDurationScale]?.scaleFactor
        ?.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(10f) ?: 1f
    withTimeoutOrNull((CARD_IN_MS * scale).toLong() + OPEN_GRACE_MS) { animate() }
}

private const val CARD_IN_MS = 240
private const val CARD_OUT_MS = 180
private const val CLOSE_GRACE_MS = 500L
private const val OPEN_GRACE_MS = 500L
private const val CARD_FROM_SCALE = 0.6f
private const val SETTLE_FRAMES = 2

val LocalCapsuleCardScale = staticCompositionLocalOf { CapsuleCardScale.DEFAULT }

internal fun Density.zoomed(factor: Float): Density = Density(density * factor, fontScale * factor)

@Composable
internal fun cardWidth() = LocalCapsuleCardScale.current.width(LocalConfiguration.current.screenWidthDp)
