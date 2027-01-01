package com.shlok.ezer.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.shlok.ezer.contracts.AttachmentFailure
import com.shlok.ezer.contracts.AttachmentFailureReason
import com.shlok.ezer.contracts.AttachmentRules
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.ui.components.FieldBar
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.components.nameWhenEmpty
import com.shlok.ezer.ui.components.pageBackground
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.HoldToTalk
import com.shlok.ezer.voice.VoiceSource
import com.shlok.ezer.voice.ui.VoiceBarCover
import com.shlok.ezer.voice.ui.VoiceConverting
import com.shlok.ezer.voice.ui.VoiceFloat
import com.shlok.ezer.voice.ui.VoicePlaceholder
import com.shlok.ezer.voice.ui.VoiceSheetHost
import com.shlok.ezer.voice.ui.holdToTalk
import com.shlok.ezer.voice.ui.rememberVoiceHold
import com.shlok.ezer.voice.ui.voiceState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun Composer(
    modifier: Modifier,
    text: String,
    onText: (String) -> Unit,
    mode: ComposerMode,
    hasHistory: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    
    working: Boolean = false,
    
    queued: List<com.shlok.ezer.contracts.QueuedFollowUp> = emptyList(),
    onQueueActions: (com.shlok.ezer.contracts.QueuedFollowUp) -> Unit = {},
    onCancelQueued: (String) -> Unit = {},
    onEditQueued: (String) -> Unit = {},
    onStartQueued: () -> Unit = {},
    
    onPlus: (() -> Unit)? = null,
    
    attachBlocked: Boolean = false,
    attachments: List<PendingAttachment> = emptyList(),
    importing: Boolean = false,
    rejected: List<AttachmentFailure> = emptyList(),
    overLimit: Int = 0,
    onRemove: (String) -> Unit = {},
    onDismissRejected: () -> Unit = {},
    
    
    quote: QuoteMessage.Quote? = null,
    onRemoveQuote: () -> Unit = {},
    /** Active in-place message edit session, if any. */
    editing: EditingMessage? = null,
    onCancelEdit: () -> Unit = {},
    
    mainModel: MainModelUi = MainModelUi(),
    onMainModel: () -> Unit = {},
    approval: ApprovalUi = ApprovalUi(),
    onApproval: () -> Unit = {},
    onResetMainModel: () -> Unit = {},
    editRequest: Int = 0,
    
    reduceMotion: Boolean = false,
    
    onFieldFocusChanged: (Boolean) -> Unit = {},
    
    voice: VoiceSource? = null,
    
    onVoiceText: (String) -> Unit = {},
    
    onVoiceSend: ((String) -> Unit)? = null,
    
    onPickSpeech: () -> Unit = {},
    
    onOpenVoicePacks: () -> Unit = {},
    
    
    steerTarget: String? = null,
    
    onVoiceHolding: (Boolean) -> Unit = {},
    sendFromIme: Boolean = false,
    draftKey: String? = null,
    
    deskHidden: List<com.shlok.ezer.core.engine.frontdesk.DeskTaskView> = emptyList(),
    
    onTaskOpen: (String) -> Unit = {},
    /** Lies on top of everything else, such as which backup model is at work. */
    notice: @Composable () -> Unit = {},
) {
    val c = EzerTheme.colors
    var fieldFocused by remember { mutableStateOf(false) }
    val busy = mode == ComposerMode.Busy
    val stoppable = mode != ComposerMode.Idle || working
    val context = LocalContext.current
    val showAttach = (onPlus != null || attachBlocked) && editing == null
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val windowInfo = LocalWindowInfo.current
    val field = remember { FocusRequester() }
    val ime = WindowInsets.ime
    val nav = WindowInsets.navigationBars
    val vh = androidx.compose.runtime.key(draftKey) { rememberVoiceHold(voice, onVoiceText, onVoiceSend?.let { send -> { text -> send(text) } }) }
    val vState = voiceState(vh)
    val voiceHolding = vh?.holding == true
    LaunchedEffect(voiceHolding) { onVoiceHolding(voiceHolding) }
    LaunchedEffect(editRequest) {
        if (editRequest > 0) {
            // No keyboard comes while a sheet still has the screen.
            withTimeoutOrNull(1_000) { snapshotFlow { windowInfo.isWindowFocused }.first { it } }
            field.requestFocus()
            keyboard?.show()
        }
    }
    val voiceGesture = vh != null && (!fieldFocused || voiceHolding)
    LaunchedEffect(ime, density, vh != null) {
        if (vh == null) return@LaunchedEffect
        var wasUp = false
        snapshotFlow { ime.getBottom(density) > 0 }.collectLatest { up ->
            val dropped = wasUp && !up
            wasUp = up
            if (dropped) {
                delay(IME_HIDE_SETTLE_MS)
                if (ime.getBottom(density) <= 0 && fieldFocused) focus.clearFocus()
            }
        }
    }
    var fieldValue by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    val shownValue = if (fieldValue.text == text) fieldValue else TextFieldValue(text, TextRange(text.length))
    Box(
        modifier.fillMaxWidth()
            .pageBackground(c.bg)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(top = 8.dp, bottom = 8.dp),
    ) {
        Column(
            Modifier.align(Alignment.TopCenter).widthIn(max = EzerTheme.dims.contentMax + EzerTheme.dims.margin * 2)
                .fillMaxWidth().padding(horizontal = EzerTheme.dims.margin),
        ) {
            notice()
            DeskPill(deskHidden, reduceMotion, onTaskOpen)
            FollowUpTray(
                queued, active = mode != ComposerMode.Idle,
                onEdit = onEditQueued, onCancel = onCancelQueued, onStartNow = onStartQueued, onActions = onQueueActions,
            )
            if (editing != null) EditMessageBanner(onCancelEdit, Modifier.padding(bottom = 6.dp))
            quote?.let { QuoteChip(it, onRemoveQuote, Modifier.padding(bottom = 6.dp)) }
            if (attachments.isNotEmpty()) PendingTray(attachments, onRemove, Modifier.padding(bottom = 2.dp))
            if (importing || rejected.isNotEmpty() || overLimit > 0) {
                Column(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (importing) Text(AttachCopy.IMPORTING, style = EzerType.Caption, color = c.ink3)
                    if (rejected.isNotEmpty() || overLimit > 0) {
                        val attachmentLimitLabel = S.chat.settingsAttachmentFileLimitMbN(count = (AttachmentRules.MAX_BYTES shr 20).toInt())
                        val why = listOfNotNull(
                            rejected.takeIf { it.isNotEmpty() }?.map { failure ->
                                when (failure.reason) {
                                    AttachmentFailureReason.TOO_LARGE -> S.chat.attachTooLarge(file = failure.name, most = attachmentLimitLabel)
                                    AttachmentFailureReason.LOW_DEVICE_SPACE -> S.chat.attachLowDeviceSpace(file = failure.name)
                                    AttachmentFailureReason.WORKSPACE_LIMIT -> S.chat.attachWorkspaceLimit(file = failure.name)
                                    AttachmentFailureReason.IO_ERROR -> S.chat.attachIoError(file = failure.name)
                                }
                            }?.joinToString("\n"),
                            overLimit.takeIf { it > 0 }?.let(AttachCopy::overLimit),
                        ).joinToString("\n")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(why, Modifier.weight(1f), style = EzerType.Caption, color = c.warn)
                            TextLink(S.design.okGotIt, onDismissRejected)
                        }
                    }
                }
            }
            if (vh != null) {
                val title = if (busy && !steerTarget.isNullOrBlank()) S.design.voiceSteerTo(task = steerTarget)
                else S.design.voiceListening
                VoiceFloat(vh, vState, title, reduceMotion)
            }
            Box(Modifier.fillMaxWidth()) {
            FieldBar(Modifier.fillMaxWidth().keepsKeyboard()) {
                val canSend = if (editing != null) EditableMessageParts.canSave(editing.originalGoal, text)
                else AttachTray.canSend(text, attachments, importing)
                val chipShown = mainModel.available && mainModel.label != null && (mainModel.override != null || mainModel.fallback)
                val oneLine = !fieldFocused && text.isEmpty() && attachments.isEmpty() && quote == null && editing == null && !chipShown && !approval.labelled
                val noting = quote != null && editing == null
                val hint = if (noting) S.chat.quoteNote else ChatCopy.placeholder(mode, hasHistory)
                ComposerLayout(oneLine, reduceMotion, Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth()) {
                        val converting = vState is HoldToTalk.State.Converting
                        if (text.isEmpty() && !converting) {
                            if (vh != null && !noting) VoicePlaceholder(ChatCopy.voicePlaceholder(mode))
                            else Text(hint, style = EzerType.Body, color = c.ink3, maxLines = 1)
                        }
                        fun sendIfReady() {
                            val ready = if (editing != null) EditableMessageParts.canSave(editing.originalGoal, text)
                            else AttachTray.canSend(text, attachments, importing)
                            if (ready) onSend()
                        }
                        BasicTextField(
                            shownValue,
                            { v -> fieldValue = v; if (v.text != text) onText(v.text) },
                            Modifier.fillMaxWidth().testTag("composer-field").nameWhenEmpty(text, hint).focusRequester(field)
                                .onPreviewKeyEvent { e ->
                                    val send = e.isCtrlPressed && (e.key == Key.Enter || e.key == Key.NumPadEnter)
                                    if (send && e.type == KeyEventType.KeyDown) sendIfReady()
                                    send
                                }
                                .alpha(if (converting) 0f else 1f)
                                .onFocusChanged { fieldFocused = it.isFocused; onFieldFocusChanged(it.isFocused) },
                            textStyle = EzerType.Body.copy(color = c.ink, textDirection = TextDirection.Content),
                            cursorBrush = SolidColor(c.accent),
                            maxLines = 5,
                            keyboardOptions = if (sendFromIme) KeyboardOptions(imeAction = ImeAction.Send) else KeyboardOptions.Default,
                            keyboardActions = if (sendFromIme) KeyboardActions(onSend = { sendIfReady() }) else KeyboardActions.Default,
                        )
                        if (converting) VoiceConverting(Modifier.align(Alignment.CenterStart))
                        if (voiceGesture && vh != null) {
                            Box(Modifier.matchParentSize().holdToTalk(vh) { field.requestFocus(); keyboard?.show() })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (showAttach) {
                            val label = AttachCopy.ADD
                            val blockedHint = S.chat.attachBlockedRunning
                            Box(
                                Modifier.size(EzerSize.IconButton).clip(CircleShape)
                                    .clickable(enabled = !importing, onClickLabel = label, onClick = {
                                        if (attachBlocked) {
                                            context.showNotice(blockedHint)
                                        } else onPlus?.invoke()
                                    }),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(EzerIcons.Plus, label, Modifier.size(20.dp), tint = c.ink)
                            }
                        }
                        MainModelChip(mainModel, onClick = onMainModel, onReset = onResetMainModel, Modifier.padding(start = 2.dp).weight(1f, fill = false))
                        ApprovalChip(approval, onApproval, Modifier.padding(horizontal = 6.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (vh != null) {
                            val hint = S.chat.voiceHoldToTalk
                            Box(
                                Modifier.size(EzerSize.IconButton).testTag("composer-mic").holdToTalk(vh) { if (vh.engineUsable) vh.toast = hint else vh.explainUnavailable() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(EzerIcons.Mic, hint, Modifier.size(EzerSize.Icon), tint = c.ink)
                            }
                        }
                        if (stoppable) {
                            Box(
                                Modifier.size(EzerSize.IconButton).clip(CircleShape)
                                    .clickable(onClickLabel = S.taskEngine.chatStop, onClick = onStop).testTag("composer-stop"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(EzerIcons.Stop, S.taskEngine.chatStop, Modifier.size(26.dp), tint = c.ink)
                            }
                        }
                        if (!stoppable || canSend) {
                            Box(
                                Modifier.size(EzerSize.IconButton)
                                    .clip(CircleShape)
                                    .background(if (canSend) c.ink else c.neutralSoft)
                                    .clickable(enabled = canSend, onClickLabel = if (editing != null) S.design.save else S.platform.chatSend) { onSend() }.testTag(if (editing != null) "composer-save-edit" else "composer-send"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(if (editing != null) EzerIcons.Check else EzerIcons.Up, if (editing != null) S.design.save else S.platform.chatSend, Modifier.size(20.dp), tint = if (canSend) c.bg else c.ink3)
                            }
                        }
                    }
                }
            }
            if (vh != null) VoiceBarCover(vh, vState, reduceMotion, Modifier.matchParentSize())
            }
            if (vh != null) VoiceSheetHost(vh, onPickSpeech, onOpenVoicePacks)
        }
    }
}

@Composable
private fun ComposerLayout(oneLine: Boolean, reduceMotion: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val t by androidx.compose.animation.core.animateFloatAsState(
        if (oneLine) 0f else 1f,
        if (reduceMotion) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween(220),
        label = "composer-lines",
    )
    androidx.compose.ui.layout.Layout(content, modifier) { ms, cs ->
        val w = cs.maxWidth
        val trail = ms[2].measure(cs.copy(minWidth = 0, minHeight = 0))
        val lead = ms[1].measure(cs.copy(minWidth = 0, minHeight = 0, maxWidth = (w - trail.width).coerceAtLeast(0)))
        val row = maxOf(lead.height, trail.height, EzerSize.IconButton.roundToPx())
        val twoStart = 14.dp.roundToPx()
        val twoEnd = 8.dp.roundToPx()
        val twoTop = 4.dp.roundToPx()
        val oneStart = lead.width + 4.dp.roundToPx()
        val oneEnd = trail.width + 4.dp.roundToPx()
        fun mix(a: Int, b: Int) = (a + (b - a) * t).toInt()
        val start = mix(oneStart, twoStart)
        val fieldW = (w - start - mix(oneEnd, twoEnd)).coerceAtLeast(0)
        val field = ms[0].measure(androidx.compose.ui.unit.Constraints(minWidth = fieldW, maxWidth = fieldW))
        val oneH = maxOf(row, field.height)
        val twoH = twoTop + field.height + row
        val h = mix(oneH, twoH)
        layout(w, h) {
            field.placeRelative(start, mix((oneH - field.height) / 2, twoTop))
            val rowTop = mix((oneH - row) / 2, twoTop + field.height)
            lead.placeRelative(0, rowTop + (row - lead.height) / 2)
            trail.placeRelative(w - trail.width, rowTop + (row - trail.height) / 2)
        }
    }
}

private const val IME_HIDE_SETTLE_MS = 450L
