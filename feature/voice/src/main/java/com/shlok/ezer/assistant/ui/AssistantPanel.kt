package com.shlok.ezer.assistant.ui

import com.shlok.ezer.ui.components.nameWhenEmpty
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.assistant.AssistantUi
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.HoldTalk
import com.shlok.ezer.voice.HoldToTalk
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.strings.voice
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.voiceEngine

private const val HOLD_MS = 300L

@Composable
internal fun AssistantPanel(
    ui: AssistantUi,
    talk: HoldTalk,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
    onMicTap: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
    onShareChoice: (Int) -> Unit,
    onOpenEzer: () -> Unit,
    onEdit: () -> Unit = {},
) {
    val colors = EzerTheme.colors
    val none = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f))
            .clickable(interactionSource = none, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(10.dp)
                .clip(RoundedCornerShape(24.dp)).background(colors.surface)
                .clickable(interactionSource = none, indication = null) {}
                .padding(horizontal = EzerTheme.rowInset, vertical = 12.dp)
                .testTag("assistant-panel"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Strings.assistant, style = EzerType.BodyStrong, color = colors.ink)
                Spacer(Modifier.weight(1f))
                Icon(
                    EzerIcons.Close, S.design.cancel, tint = colors.ink3,
                    modifier = Modifier.size(22.dp).clickable(onClick = onDismiss),
                )
            }
            ScreenRow(ui, onShareChoice)
            Heard(ui, talk, onOpenEzer)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.weight(1f).clip(EzerShapes.Chip).background(colors.fill)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    if (ui.draft.isEmpty()) Text(S.voice.assistantHint, style = EzerType.Body, color = colors.ink3)
                    BasicTextField(
                        ui.draft, { ui.draft = it },
                        textStyle = EzerType.Body.copy(color = colors.ink),
                        cursorBrush = SolidColor(colors.accent),
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 22.dp).onFocusChanged { if (it.isFocused) onEdit() }.testTag("assistant-input").nameWhenEmpty(ui.draft, S.voice.assistantHint),
                    )
                }
                MicButton(talk, onMicTap, onHoldStart, onHoldEnd)
                val canSend = ui.draft.isNotBlank() || (ui.screen != null && ui.attach && ui.shareBlocked == null) || ui.collecting
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(if (canSend) colors.accent else colors.fill)
                        .clickable(enabled = canSend, onClick = onSend).testTag("assistant-send"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(EzerIcons.Up, S.platform.chatSend, tint = if (canSend) colors.onAccent else colors.ink3, modifier = Modifier.size(20.dp))
                }
            }
        }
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

@Composable
private fun Heard(ui: AssistantUi, talk: HoldTalk, onOpenEzer: () -> Unit) {
    val colors = EzerTheme.colors
    val state by talk.hold.state.collectAsState()
    when (val s = state) {
        is HoldToTalk.State.Listening -> Text(
            (s.stable + s.tail).ifBlank { S.design.voiceListening + "…" },
            style = EzerType.Body, color = colors.ink, maxLines = 4, overflow = TextOverflow.Ellipsis,
        )
        HoldToTalk.State.Converting -> Text(S.voiceEngine.converting, style = EzerType.Caption, color = colors.ink3)
        else -> ui.note?.let {
            Text(
                it, style = EzerType.Caption, color = colors.warn,
                modifier = if (ui.noteOpensEzer) Modifier.clickable(onClick = onOpenEzer) else Modifier,
            )
        }
    }
}

@Composable
private fun MicButton(talk: HoldTalk, onTap: () -> Unit, onHoldStart: () -> Unit, onHoldEnd: () -> Unit) {
    val colors = EzerTheme.colors
    val listening = talk.active && !talk.released
    val desc = S.voice.assistantMic
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(if (listening) colors.accent else colors.fill)
            .semantics { contentDescription = desc }
            .testTag("assistant-mic")
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    // A long press on a microphone that is on turns it off like a short one. It must not send.
                    if (talk.active && !talk.released) {
                        if (waitForUpOrCancellation() != null) onTap()
                        return@awaitEachGesture
                    }
                    val tapped = withTimeoutOrNull(HOLD_MS) { waitForUpOrCancellation() != null }
                    if (tapped != null) {
                        if (tapped) onTap()
                        return@awaitEachGesture
                    }
                    onHoldStart()
                    do {
                        val e = awaitPointerEvent()
                    } while (e.changes.any { it.pressed })
                    onHoldEnd()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(EzerIcons.Mic, null, tint = if (listening) colors.onAccent else colors.ink2, modifier = Modifier.size(20.dp))
    }
}
