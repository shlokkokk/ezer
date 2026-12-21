package com.shlok.ezer.chat.ui

import com.shlok.ezer.core.agent.GoalChecklist
import com.shlok.ezer.core.agent.QuoteMessage
import com.shlok.ezer.core.agent.AttachedPage
import com.shlok.ezer.ui.components.DirectionalIcon
import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.shlok.ezer.R
import com.shlok.ezer.cap.web.KeptPage
import com.shlok.ezer.takeover.Takeover
import com.shlok.ezer.contracts.SteerNote
import com.shlok.ezer.contracts.SteerState
import com.shlok.ezer.contracts.unconsumed
import com.shlok.ezer.ui.components.floatShadow
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.shlok.ezer.browser.ui.SentPage
import com.shlok.ezer.settings.ui.StatusCopy
import com.shlok.ezer.ui.MarkdownModel
import com.shlok.ezer.ui.MarkdownText

@Composable
internal fun JumpHighlight(active: Boolean, reduceMotion: Boolean, content: @Composable () -> Unit) {
    val c = EzerTheme.colors
    val alpha by animateFloatAsState(if (active) 1f else 0f, if (reduceMotion) snap() else tween(260), label = "jump-highlight")
    Box(
        Modifier.fillMaxWidth()
            .background(c.accent.copy(alpha = 0.12f * alpha), EzerShapes.Card),
    ) { content() }
}

internal fun LazyListScope.exchange(
    index: Int, ex: Exchange, conversationId: String?, stage: Takeover.Stage, vm: ChatViewModel, reduceMotion: Boolean,
    openRun: (String) -> Unit,
    kept: KeptPage? = null,
    
    highlightKey: String? = null,
    
    gapAbove: androidx.compose.ui.unit.Dp = 0.dp,
    
    deskCards: List<com.shlok.ezer.core.frontdesk.DeskTaskView> = emptyList(),
    onTaskDetail: (String) -> Unit = {},
    
    taskTitle: String = "",
    
    via: String? = null,
) {
    if (ex.deskReply != null) {
        deskExchange(index, ex, conversationId, reduceMotion, highlightKey, gapAbove, vm, deskCards, onTaskDetail, via)
        return
    }
    directTurnHead(index, ex, conversationId, taskTitle.ifBlank { ChatCopy.plainTitle(ex.goal) }, vm, stage, reduceMotion, highlightKey, openRun)
    ex.draft?.takeIf(String::isNotBlank)?.let { draft -> item("d$index") { DraftText(draft, ex.waitingForModel) } }
    item("r$index") {
        JumpHighlight(highlightKey == "r$index", reduceMotion) {
            TurnReply(ex.status, "r$index", conversationId = conversationId)
        }
    }
    keptPageRow(index, ex, kept, vm::closeKeptPage)
    if (ex.audios.isNotEmpty()) item("au$index") { GeneratedAudioCards(ex.audios, vm) }
    if (ex.photos.isNotEmpty()) item("p$index") {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { GeneratedPhotos(ex.photos, conversationId, 292.dp) }
    }
    if (ex.videos.isNotEmpty()) item("vi$index") { GeneratedVideoCards(ex.videos, vm) }
    if (ex.miniapps.isNotEmpty()) item("ma$index") { com.shlok.ezer.miniapp.ui.MiniAppCards(ex.miniapps) }
    if (ex.files.isNotEmpty()) item("f$index") {
        JumpHighlight(highlightKey == "f$index", reduceMotion) { FileCards(ex.files) }
    }
    learningNotes(index, ex, vm)
}

internal fun steersAroundDraft(steers: List<SteerNote>): Pair<List<SteerNote>, List<SteerNote>> {
    val visible = steers.filterNot { it.state == SteerState.Withdrawn }
    val first = visible.indexOfFirst { it.state.unconsumed }.let { if (it < 0) visible.size else it }
    return visible.take(first) to visible.drop(first)
}

internal fun withdrawableSteer(exchanges: List<Exchange>, key: String): SteerNote? = exchanges.mapIndexedNotNull { i, ex ->
    if (ex.status.isActive()) ex.steers.firstOrNull { key == "m$i-${it.id}" && it.state.unconsumed && !it.remote } else null
}.firstOrNull()

internal fun ExchangeStatus.isActive() =
    this !is ExchangeStatus.Done && this !is ExchangeStatus.Failed && this !is ExchangeStatus.Cancelled

@Composable
internal fun UserBubble(
    text: String,
    conversationId: String?,
    note: String? = null,
    key: String = "",
    edited: Boolean = false,
    editHistory: List<String> = emptyList(),
    turnIndex: Int = -1,
    
    source: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val paged = remember(text) { AttachedPage.parse(text) }
    val quoted = remember(text) { QuoteMessage.parse(paged.words) }
    val attached = remember(text) { AttachmentMessage.parse(quoted.words) }
    var showEdits by remember(key, editHistory.size) { mutableStateOf(false) }
    val maxHistoryHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp * 0.28f
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 14.dp), contentAlignment = Alignment.CenterEnd) {
        val max = maxWidth * 0.8f
        Column(horizontalAlignment = Alignment.End) {
            val hasHistory = editHistory.isNotEmpty()
            if (edited || hasHistory) {
                Text(
                    stringResource(if (showEdits && hasHistory) R.string.chat_hide_edits else R.string.chat_edited_badge),
                    Modifier
                        .padding(bottom = 3.dp, end = 4.dp)
                        .then(
                            if (hasHistory) {
                                Modifier.clickable { showEdits = !showEdits }.testTag("user-edited-history-$turnIndex")
                            } else Modifier,
                        ),
                    style = EzerType.Hint,
                    color = if (hasHistory) EzerTheme.colors.accent else EzerTheme.colors.ink3,
                )
                if (showEdits && hasHistory) {
                    val colors = EzerTheme.colors
                    Column(
                        Modifier
                            .padding(bottom = 4.dp)
                            .widthIn(max = max)
                            .heightIn(max = maxHistoryHeight)
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        editHistory.forEachIndexed { idx, rawPrev ->
                            val age = editHistory.size - idx
                            val alpha = (0.72f - (age - 1) * 0.08f).coerceAtLeast(0.42f)
                            val words = EditableMessageParts.parse(rawPrev).words.ifBlank { rawPrev }
                            Box(
                                Modifier
                                    .widthIn(max = max)
                                    .background(colors.userBubble.copy(alpha = alpha), EzerShapes.UserBubble)
                                    .clip(EzerShapes.UserBubble)
                                    .clickable { copyMessage(context, words) },
                            ) {
                                Text(
                                    words,
                                    Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                                    style = BubbleText,
                                    color = colors.ink.copy(alpha = alpha),
                                )
                            }
                        }
                    }
                }
            }
            paged.page?.let { SentPage(it, max) }
            quoted.quote?.let { SentQuote(it, max) }
            if (attached.hasAttachments) {
                SentAttachments(attached, conversationId, max) { item ->
                    val id = conversationId ?: return@SentAttachments
                    scope.launch { if (!AttachFiles.openSent(context, id, item.path)) Toast.makeText(context, AttachCopy.GONE, Toast.LENGTH_SHORT).show() }
                }
            }
            if (attached.hasAttachments && attached.words.isNotEmpty()) Spacer(Modifier.size(6.dp))
            if ((!attached.hasAttachments || attached.words.isNotEmpty()) && (paged.page == null || quoted.words.isNotEmpty())) UserMessage(conversationId, attached.words.takeIf { attached.hasAttachments } ?: quoted.words, ChatThumbWidth) { words ->
                val colors = EzerTheme.colors
                val bubble = colors.userBubble
                CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(colors.accent, colors.accent.copy(alpha = 0.3f))) {
                    MessageArea(
                        key, QuoteMessage.From.You, words, "selectable-user",
                        Modifier.widthIn(max = max).background(bubble, EzerShapes.UserBubble),
                        lifted = { LiftedMessage(EzerShapes.UserBubble, bubble) { UserBubbleText(words, source) } },
                    ) { UserBubbleText(words, source) }
                }
            }
            note?.let { Text(it, Modifier.padding(top = 3.dp, end = 4.dp), style = EzerType.Hint, color = EzerTheme.colors.ink3) }
            if (edited) {
                val c = EzerTheme.colors
                val onResend = LocalResendEditedTurn.current
                if (onResend != null && turnIndex >= 0) {
                    Row(
                        Modifier
                            .padding(top = 4.dp, end = 4.dp)
                            .clickable { onResend(turnIndex) }
                            .testTag("user-edited-resend-$turnIndex"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(EzerIcons.Refresh, null, Modifier.size(12.dp), tint = c.accent)
                        Text(stringResource(R.string.chat_edited_resend), style = EzerType.Hint, color = c.accent)
                    }
                }
            }
        }
    }
}

@Composable
private fun UserBubbleText(words: String, source: String? = null) {
    val padding = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
    if (source == null) {
        Text(words, padding, style = BubbleText, color = EzerTheme.colors.ink)
        return
    }
    val lastLine = remember { IntArray(1) }
    androidx.compose.ui.layout.Layout(
        content = {
            Text(words, style = BubbleText, color = EzerTheme.colors.ink, onTextLayout = { r ->
                lastLine[0] = if (r.lineCount == 0) 0 else kotlin.math.ceil(r.getLineRight(r.lineCount - 1)).toInt()
            })
            Text(source, style = EzerType.Micro, color = EzerTheme.colors.ink3, maxLines = 1)
        },
        modifier = padding,
    ) { measurables, constraints ->
        val text = measurables[0].measure(constraints.copy(minWidth = 0))
        val tag = measurables[1].measure(androidx.compose.ui.unit.Constraints())
        val gap = 8.dp.roundToPx()
        val tail = lastLine[0] + gap + tag.width
        val inline = !constraints.hasBoundedWidth || tail <= constraints.maxWidth
        val width = maxOf(text.width, if (inline) tail else tag.width).coerceAtMost(if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE)
        val textBase = text[androidx.compose.ui.layout.LastBaseline]
        val tagBase = tag[androidx.compose.ui.layout.FirstBaseline]
        val tagY = if (inline && textBase != androidx.compose.ui.layout.AlignmentLine.Unspecified && tagBase != androidx.compose.ui.layout.AlignmentLine.Unspecified) {
            textBase - tagBase
        } else if (inline) text.height - tag.height else text.height + 2.dp.roundToPx()
        val height = maxOf(text.height, tagY + tag.height)
        layout(width, height) {
            text.placeRelative(0, 0)
            tag.placeRelative(width - tag.width, tagY)
        }
    }
}

@Composable
private fun LiftedMessage(shape: Shape, color: Color, content: @Composable () -> Unit) {
    Box(
        Modifier.floatShadow(EzerTheme.colors, shape).background(color, shape).clip(shape)
            .wrapContentHeight(Alignment.Top, unbounded = true),
    ) { content() }
}

private val ChatThumbWidth = 110.dp

@Composable
private fun DraftText(text: String, generating: Boolean) {
    MarkdownText(
        text, AnswerText.copy(color = EzerTheme.colors.ink),
        Modifier.padding(bottom = ReplyGap).answerSurface(), streaming = generating,
    )
}

@Composable
internal fun SteerSupplement(text: String) {
    Box(
        Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Text(text, Modifier.padding(horizontal = 4.dp), style = SupplementText, color = EzerTheme.colors.inkSoft)
    }
}

@Composable
internal fun AnswerArea(key: String, answer: String, modifier: Modifier, content: @Composable () -> Unit) {
    val plain = remember(answer) { MarkdownModel.toPlainText(answer) }
    MessageArea(
        key, QuoteMessage.From.Ezer, plain, "selectable-answer", modifier,
        lifted = {
            LiftedMessage(EzerShapes.AnswerBubble, EzerTheme.colors.surface) {
                MarkdownText(answer, AnswerText.copy(color = EzerTheme.colors.ink), Modifier.padding(horizontal = 14.dp, vertical = 12.dp), streaming = false)
            }
        },
    ) { content() }
}

internal val ReplyGap = 8.dp

@Composable
internal fun Modifier.answerSurface(): Modifier =
    background(EzerTheme.colors.answer, EzerShapes.AnswerBubble)
        .padding(horizontal = 13.dp, vertical = 10.dp)

internal val TurnGap = 12.dp

internal fun turnGapAbove(exchanges: List<Exchange>, i: Int): androidx.compose.ui.unit.Dp {
    val ex = exchanges.getOrNull(i) ?: return 0.dp
    return if (i > 0 && ex.deskReply != null && ex.goal.isEmpty()) TurnGap - ReplyGap else 0.dp
}

internal fun viaShown(exchanges: List<Exchange>, i: Int): String? {
    val ex = exchanges.getOrNull(i) ?: return null
    return ex.via?.takeIf { it.isNotBlank() && ex.goal.isNotEmpty() }
}

@Composable
internal fun Spinner(modifier: Modifier, spinning: Boolean, track: Color, head: Color) {
    val turn = if (!spinning) 0f else rememberInfiniteTransition(label = "spin").animateFloat(
        0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "spin",
    ).value
    Box(
        modifier.graphicsLayer { rotationZ = turn }
            .border(2.dp, track, CircleShape)
            .border(
                2.dp,
                Brush.sweepGradient(0f to Color.Transparent, 0.62f to Color.Transparent, 0.63f to head, 0.88f to head, 0.89f to Color.Transparent),
                CircleShape,
            ),
    )
}
