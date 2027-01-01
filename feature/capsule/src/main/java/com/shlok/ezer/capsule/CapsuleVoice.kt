package com.shlok.ezer.capsule

import com.shlok.ezer.ui.theme.EzerType
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.LaunchedEffect
import com.shlok.ezer.ui.theme.EzerMotion
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.ui.components.Spinner
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.i18n.elapsedClock
import com.shlok.ezer.voice.ui.VoiceWave
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.voice.HoldTalk
import com.shlok.ezer.voice.HoldToTalk
import com.shlok.ezer.voice.TalkDrop
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.capsule
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.voiceEngine

object CapsuleVoice {
    
    private const val SENT_CHARS = 12

    
    fun sent(kind: CardInputKind, text: String): String {
        val head = text.trim().let { if (it.length > SENT_CHARS) it.takeWhole(SENT_CHARS) + "…" else it }
        return when (kind) {
            CardInputKind.Steer -> S.capsule.voiceSteered(words = head)
            CardInputKind.Answer -> S.capsule.voiceAnswered(words = head)
            CardInputKind.Continue, CardInputKind.Start -> S.capsule.voiceSent(words = head)
        }
    }

    
    fun title(card: CardView?): String {
        val input = card?.let(CapsuleCards::input)?.kind ?: return S.design.voiceListening
        val goal = when (card) {
            is CardView.Detail -> card.run.run.goal
            is CardView.Chat -> card.run?.run?.goal ?: card.title.takeIf { card.target != null }
            is CardView.Kept -> null
        }?.takeIf { it.isNotBlank() }
        return when (input) {
            CardInputKind.Steer -> goal?.let { S.design.voiceSteerTo(task = it) } ?: S.design.voiceListening
            CardInputKind.Answer -> S.capsule.voiceAnswerTitle
            CardInputKind.Continue, CardInputKind.Start -> goal?.let { S.capsule.voiceContinueTitle(title = it) } ?: S.design.voiceListening
        }
    }
}

private val PanelGap = 16.dp
private val TargetsGap = 18.dp
private val TargetSize = 62.dp
private val PanelShape = RoundedCornerShape(24.dp)
private val HeadText = EzerType.Caption
private val TimeText = EzerType.Caption.copy(fontFeatureSettings = "tnum")
private val ChipText = EzerType.Micro
private val SaidText = EzerType.Title.copy(lineHeight = 26.sp, fontWeight = FontWeight.Normal)
private val FootText = EzerType.Hint.copy(textAlign = TextAlign.Center)
private val TargetText = EzerType.Label.copy(
    shadow = Shadow(Color.Black.copy(alpha = 0.4f), Offset(0f, 1f), 3f),
)

private const val DIM = 0.28f

@Composable
internal fun CapsuleVoicePanel(
    talk: HoldTalk, anchorTop: Int, anchorBottom: Int, insetTop: Int, insetBottom: Int, tapSends: Boolean = false,
    onCancel: (() -> Unit)? = null, onSend: () -> Unit = {},
) {
    if (!talk.active) return
    val c = EzerTheme.colors
    val state by talk.hold.state.collectAsState()
    val view = LocalView.current
    val dim by animateFloatAsState(DIM, if (EzerTheme.reduceMotion) snap() else tween(200), label = "voice-dim")
    var below by remember { mutableStateOf(false) }
    fun Rect.onScreen(): Rect {
        val at = IntArray(2).also(view::getLocationOnScreen)
        return translate(Offset(at[0].toFloat(), at[1].toFloat()))
    }
    Layout(
        content = {
            // While a finger holds the capsule these are places to drop the words. After a tap the card has buttons instead.
            if (talk.byTouch) Targets(talk, show = !talk.released) { cancel, edit ->
                talk.cancelAt = cancel.onScreen()
                talk.editAt = edit.onScreen()
            } else Box(Modifier)
            Panel(talk, state, below, tapSends, onCancel?.takeIf { !talk.byTouch }, onSend)
        },
        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)).testTag("capsule-voice"),
    ) { measurables, cons ->
        val loose = cons.copy(minWidth = 0, minHeight = 0)
        val targets = measurables[0].measure(loose)
        val panel = measurables[1].measure(loose)
        val gap = PanelGap.roundToPx()
        val between = if (targets.height > 0) TargetsGap.roundToPx() else 0
        val total = targets.height + between + panel.height
        val top = insetTop + gap
        val bottom = cons.maxHeight - insetBottom - gap
        val goBelow = anchorTop - gap - total < top
        if (goBelow != below) below = goBelow
        val groupTop = (if (goBelow) anchorBottom + gap else anchorTop - gap - total)
            .coerceAtMost(bottom - total).coerceAtLeast(top)
        layout(cons.maxWidth, cons.maxHeight) {
            if (goBelow) {
                panel.place((cons.maxWidth - panel.width) / 2, groupTop)
                targets.place((cons.maxWidth - targets.width) / 2, groupTop + panel.height + between)
            } else {
                targets.place((cons.maxWidth - targets.width) / 2, groupTop)
                panel.place((cons.maxWidth - panel.width) / 2, groupTop + targets.height + between)
            }
        }
    }
}

@Composable
private fun Targets(talk: HoldTalk, show: Boolean, onPlaced: (Rect, Rect) -> Unit) {
    val at = remember { arrayOf(Rect.Zero, Rect.Zero) }
    Row(
        Modifier.alpha(if (show) 1f else 0f),
        horizontalArrangement = Arrangement.spacedBy(56.dp),
    ) {
        Target(EzerIcons.Close, S.capsule.voiceCancel, hot = show && talk.aim == TalkDrop.Cancel, bad = true) {
            at[0] = it
            if (!at[1].isEmpty) onPlaced(at[0], at[1])
        }
        Target(EzerIcons.Edit, S.capsule.voiceEdit, hot = show && talk.aim == TalkDrop.Edit, bad = false) {
            at[1] = it
            if (!at[0].isEmpty) onPlaced(at[0], at[1])
        }
    }
}

@Composable
private fun Target(icon: ImageVector, label: String, hot: Boolean, bad: Boolean, onPlaced: (Rect) -> Unit) {
    val c = EzerTheme.colors
    val scale by animateFloatAsState(if (hot) 1.18f else 1f, if (EzerTheme.reduceMotion) snap() else tween(150), label = "target")
    val fill = when {
        !hot -> c.surface.copy(alpha = 0.95f)
        bad -> c.bad
        else -> c.accent
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.size(TargetSize)
                .onGloballyPositioned { onPlaced(it.boundsInWindow()) }
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .glass(c, CircleShape, need = false)
                .background(fill, CircleShape)
                .testTag(if (bad) "capsule-voice-cancel" else "capsule-voice-edit"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(24.dp), tint = if (hot) c.onAccent else c.ink)
        }
        Text(label, style = TargetText, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun Panel(
    talk: HoldTalk, state: HoldToTalk.State, below: Boolean, tapSends: Boolean, onCancel: (() -> Unit)?, onSend: () -> Unit,
) {
    val c = EzerTheme.colors
    val still = EzerTheme.reduceMotion
    val listening = state as? HoldToTalk.State.Listening
    val converting = talk.released || state is HoldToTalk.State.Converting
    val aim = if (converting) TalkDrop.Send else talk.aim
    val cancel = aim == TalkDrop.Cancel
    val edit = aim == TalkDrop.Edit
    val shown = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { if (!still) shown.animateTo(1f, tween(220, easing = EzerMotion.Decelerate)) }
    Column(
        Modifier.padding(horizontal = 14.dp).widthIn(max = 420.dp).fillMaxWidth()
            .graphicsLayer {
                alpha = shown.value
                val scale = 0.94f + 0.06f * shown.value
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0.5f, if (below) 0f else 1f)
            }
            .glass(c, PanelShape, need = false)
            .then(if (cancel) Modifier.border(1.5.dp, c.bad, PanelShape) else Modifier)
            .padding(horizontal = 20.dp, vertical = 18.dp)
            .testTag("capsule-voice-panel"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val dot = when {
                cancel -> c.bad
                edit || converting -> c.ink2
                else -> c.accent
            }
            Box(Modifier.size(8.dp).drawBehind { drawCircle(dot) })
            Text(talk.title, Modifier.weight(1f), style = HeadText, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            listening?.let { Text(elapsedClock(it.elapsedMs), style = TimeText, color = c.ink3) }
        }
        val heard = listening?.let { it.stable + it.tail }.orEmpty()
        val style = if (cancel) SaidText.copy(textDecoration = TextDecoration.LineThrough) else SaidText
        val modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 52.dp).alpha(if (cancel) 0.4f else 1f)
        if (heard.isNotEmpty()) com.shlok.ezer.voice.ui.HeardText(listening?.stable.orEmpty(), listening?.tail.orEmpty(), style, maxLines = 5, modifier)
        else Text(
            if (converting) S.voiceEngine.converting else S.voiceEngine.sayNow,
            if (converting) modifier.testTag("capsule-voice-converting") else modifier,
            style = style, color = if (converting) c.ink2 else c.ink3, maxLines = 5, overflow = TextOverflow.Ellipsis,
        )
        Row(Modifier.fillMaxWidth().padding(top = 14.dp).heightIn(min = if (onCancel != null) KeyTouch else 22.dp), verticalAlignment = Alignment.CenterVertically) {
            val keys = onCancel != null && !converting
            if (keys) Key(EzerIcons.Close, S.capsule.voiceCancel, c.fill, c.ink, "capsule-voice-cancel", onCancel)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                if (converting) Spinner(Modifier.size(20.dp), spinning = !still, track = c.accentSoft, head = c.accent)
                else VoiceWave(listening?.level ?: 0f, flat = cancel, reduceMotion = still, color = if (cancel || edit) c.ink3 else c.accent)
            }
            if (keys) Key(EzerIcons.Up, S.capsule.voiceSend, c.accent, c.onAccent, "capsule-voice-send", onSend)
        }
        if (converting) return@Column
        val foot = when {
            !talk.byTouch && tapSends -> S.capsule.arcTalkFoot
            !talk.byTouch -> S.capsule.voiceFootA11y
            cancel -> S.capsule.voiceFootCancel
            edit -> S.capsule.voiceFootEdit
            listening?.live == true -> (if (below) S.capsule.voiceFootSendDown else S.capsule.voiceFootSendUp)
            else -> (if (below) S.capsule.voiceFootConvertDown else S.capsule.voiceFootConvertUp)
        }
        Text(foot, Modifier.fillMaxWidth().padding(top = 12.dp), style = FootText, color = c.ink3)
        if (talk.engine.isNotEmpty()) Text(
            talk.engine, Modifier.fillMaxWidth().padding(top = 2.dp), style = ChipText.copy(textAlign = TextAlign.Center), color = c.ink3, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Key(icon: ImageVector, label: String, fill: Color, ink: Color, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.size(KeyTouch).clip(CircleShape).background(fill).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(24.dp), tint = ink) }
}

private val KeyTouch = 56.dp
