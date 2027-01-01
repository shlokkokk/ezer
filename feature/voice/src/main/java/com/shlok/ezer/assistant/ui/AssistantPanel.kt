package com.shlok.ezer.assistant.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.assistant.AssistantUi
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.voice
import com.shlok.ezer.ui.components.nameWhenEmpty
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.HoldTalk
import com.shlok.ezer.voice.HoldToTalk
import kotlin.math.sqrt

@Composable
internal fun AssistantPanel(
    ui: AssistantUi,
    talk: HoldTalk,
    sendsInMs: Int,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
    onMicTap: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
    onShareChoice: (Int) -> Unit,
    onOpenEzer: () -> Unit,
    onEdit: () -> Unit = {},
) {
    val state by talk.hold.state.collectAsState()
    val listening = state as? HoldToTalk.State.Listening
    val mic = when {
        ui.sending -> PanelMic.Sending
        state == HoldToTalk.State.Converting || talk.active && talk.released -> PanelMic.Writing
        talk.active -> PanelMic.On
        else -> PanelMic.Off
    }
    AssistantPanel(
        ui, mic, heard = listening?.let { it.stable + it.tail }.orEmpty(),
        // Speech stays in the lower part of the scale, and this spreads it out.
        level = { (talk.hold.state.value as? HoldToTalk.State.Listening)?.level?.let(::sqrt) ?: 0f },
        sendsInMs, onSend, onDismiss, onMicTap, onHoldStart, onHoldEnd, onShareChoice, onOpenEzer, onEdit,
    )
}

/** Comes up from below. The microphone in the middle says what is going on, and the words are under it. */
@Composable
internal fun AssistantPanel(
    ui: AssistantUi, mic: PanelMic, heard: String, level: () -> Float, sendsInMs: Int,
    onSend: () -> Unit, onDismiss: () -> Unit, onMicTap: () -> Unit, onHoldStart: () -> Unit, onHoldEnd: () -> Unit,
    onShareChoice: (Int) -> Unit, onOpenEzer: () -> Unit, onEdit: () -> Unit,
) {
    val colors = EzerTheme.colors
    val still = EzerTheme.reduceMotion
    val close by rememberUpdatedState(onDismiss)
    val up = remember { Animatable(if (ui.opened == 0 || still) 1f else 0f) }
    LaunchedEffect(ui.opened) {
        if (ui.opened == 0 || still) return@LaunchedEffect
        up.snapTo(0f)
        up.animateTo(1f, EzerMotion.standard(false))
    }
    var typing by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = 0.32f * up.value) }
            // Plain touches: as buttons these two would swallow everything in them for a screen reader.
            .pointerInput(Unit) { detectTapGestures { close() } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(10.dp)
                .graphicsLayer { translationY = (1f - up.value) * (size.height + 40.dp.toPx()) }
                .clip(EzerShapes.Sheet).background(colors.surface)
                .pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = EzerTheme.rowInset).padding(bottom = 14.dp)
                .testTag("assistant-panel"),
            verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(Strings.assistant, style = EzerType.BodyStrong, color = colors.ink)
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onDismiss), contentAlignment = Alignment.CenterEnd) {
                    Icon(EzerIcons.Close, S.design.cancel, tint = colors.ink3, modifier = Modifier.size(22.dp))
                }
            }
            MicStage(ui, mic, heard, level, sendsInMs, small = typing && mic == PanelMic.Off, onMicTap, onHoldStart, onHoldEnd, onOpenEzer)
            Column(Modifier.fillMaxWidth()) { ScreenRow(ui, onShareChoice) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.weight(1f).clip(EzerShapes.Chip).background(colors.fill)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    if (ui.draft.isEmpty()) Text(S.voice.assistantHint, style = EzerType.Body, color = colors.ink3)
                    BasicTextField(
                        ui.draft, { ui.draft = it },
                        textStyle = EzerType.Body.copy(color = colors.ink),
                        cursorBrush = SolidColor(colors.accent),
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 22.dp).onFocusChanged { typing = it.isFocused; if (it.isFocused) onEdit() }
                            .testTag("assistant-input").nameWhenEmpty(ui.draft, S.voice.assistantHint),
                    )
                }
                // While the words go out by themselves the ring above already says so.
                val canSend = mic != PanelMic.Sending && (ui.draft.isNotBlank() || (ui.screen != null && ui.attach && ui.shareBlocked == null) || ui.collecting)
                if (canSend) Box(
                    Modifier.size(48.dp).clip(CircleShape).background(colors.accent).clickable(role = Role.Button, onClick = onSend).testTag("assistant-send"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(EzerIcons.Up, S.platform.chatSend, tint = colors.onAccent, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun MicStage(
    ui: AssistantUi, mic: PanelMic, heard: String, level: () -> Float, sendsInMs: Int, small: Boolean,
    onMicTap: () -> Unit, onHoldStart: () -> Unit, onHoldEnd: () -> Unit, onOpenEzer: () -> Unit,
) {
    val colors = EzerTheme.colors
    val still = EzerTheme.reduceMotion
    // With the keyboard open there is little room left.
    val share by animateFloatAsState(if (small) 0.2f else 0.38f, EzerMotion.standard(still), label = "share")
    MicDisc(
        mic, level, ui.woken, sendsInMs, onMicTap, onHoldStart, onHoldEnd,
        Modifier.widthIn(max = 148.dp).fillMaxWidth(share).aspectRatio(1f),
    )
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(micTitle(mic), style = EzerType.BodyStrong, color = if (mic == PanelMic.Off) colors.ink2 else colors.accent, textAlign = TextAlign.Center)
        val note = ui.note
        Text(
            when {
                mic == PanelMic.On && heard.isNotBlank() -> heard
                mic == PanelMic.On -> S.voice.micOnSub
                mic == PanelMic.Writing -> S.voice.micWritingSub
                note != null -> note
                mic == PanelMic.Sending -> S.voice.wakeSending
                else -> S.voice.micOffSub
            },
            Modifier.padding(top = 2.dp).then(if (note != null && ui.noteOpensEzer && mic == PanelMic.Off) Modifier.clickable(onClick = onOpenEzer) else Modifier),
            style = if (heard.isNotBlank() && mic == PanelMic.On) EzerType.Body else EzerType.Caption,
            color = if (heard.isNotBlank() && mic == PanelMic.On) colors.ink else colors.ink2,
            minLines = 1, maxLines = 4, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ScreenRow(ui: AssistantUi, onShareChoice: (Int) -> Unit) {
    val colors = EzerTheme.colors
    if (ui.collecting) {
        Text(S.voice.assistantScreenReading, style = EzerType.Caption, color = colors.ink3)
        return
    }
    val screen = ui.screen ?: return
    val app = screen.shot.screen.app
    ui.shareBlocked?.let { (_, label) ->
        Text(S.voice.assistantShareBlocked(app = label), style = EzerType.Caption, color = colors.ink2)
        Row {
            TextButton({ onShareChoice(1) }) { Text(S.device.appaccessShareAllow) }
            TextButton({ onShareChoice(2) }) { Text(S.device.appaccessShareUnblock) }
        }
        return
    }
    if (screen.shot.screen.blocked) {
        Text(S.voice.assistantScreenBlocked(app = app), style = EzerType.Caption, color = colors.ink3)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        screen.thumb?.let {
            Image(
                it, null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(width = 36.dp, height = 64.dp).clip(EzerShapes.Micro)
                    .background(colors.fill),
                alpha = if (ui.attach) 1f else 0.35f,
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(
            if (ui.attach) S.voice.assistantScreenOf(app = app) else S.voice.assistantScreenDropped(app = app),
            style = EzerType.Caption, color = if (ui.attach) colors.ink2 else colors.ink3,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        TextButton({ ui.attach = !ui.attach }) {
            Text(if (ui.attach) S.voice.assistantScreenRemove else S.voice.assistantScreenAdd)
        }
    }
}
