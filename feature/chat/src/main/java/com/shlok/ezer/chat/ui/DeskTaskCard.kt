package com.shlok.ezer.chat.ui

import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.core.engine.frontdesk.DeskStep
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import com.shlok.ezer.core.run.record.RunEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.chat.ChatReduce
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.core.engine.frontdesk.DeskTaskPhase
import com.shlok.ezer.core.engine.frontdesk.DeskTaskView
import com.shlok.ezer.ui.components.cardSurface
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat

private const val CARD_STEPS_SHOWN = 6

internal fun LazyListScope.deskTaskCards(
    cards: List<DeskTaskView>, highlightKey: String?, reduceMotion: Boolean, vm: ChatViewModel, onDetail: (String) -> Unit,
) {
    cards.forEach { view ->
        val key = deskCardKey(view.taskId)
        item(key) {
            JumpHighlight(highlightKey == key, reduceMotion) {
                if (view.inProgress) DeskTaskCard(view, key, reduceMotion, vm, onDetail)
                else TaskDoneRow(view.title, view.state, key) { onDetail(view.taskId) }
            }
        }
    }
}

@Composable
private fun DeskTaskCard(view: DeskTaskView, key: String, reduceMotion: Boolean, vm: ChatViewModel, onDetail: (String) -> Unit) {
    val style = deskPhaseStyle(view)
    val needsYou = view.state == DeskTaskPhase.NeedsYou && view.need != null
    val source = remember(view.taskId) { vm.runActivities(view.taskId) }
    val activities = source?.collectAsState()?.value.orEmpty()
    val steps = remember(activities) { deskActionSteps(activities, vm.toolLabels::label, vm.appLabel) }
    val line = when {
        view.jumpTo != null && view.line != null -> view.line
        view.state == DeskTaskPhase.NeedsYou -> view.line ?: style.label
        view.state == DeskTaskPhase.Queued -> style.label
        else -> null
    }
    TaskCard(
        key, view.taskId, view.title, view.state, line, view.jumpTo?.let { to -> { vm.openConversation(to) } }, view.startedAt, steps,
        reduceMotion, onStop = { vm.cancelDeskTask(view.taskId) }, onDetail = { onDetail(view.taskId) },
        need = if (needsYou) ({ DeskNeedCard(view, needCardKey(view.taskId), { vm.answerDeskTask(view.taskId, it) }, { vm.cancelDeskTask(view.taskId) }, vm) }) else null,
    )
}

@Composable
internal fun TaskCard(
    key: String, stateKey: String, title: String, phase: DeskTaskPhase, line: String?, onLine: (() -> Unit)?,
    startedAt: Long?, steps: List<DeskStep>, reduceMotion: Boolean,
    onStop: () -> Unit, onDetail: (() -> Unit)?, need: (@Composable () -> Unit)?,
) {
    val c = EzerTheme.colors
    val waiting = phase == DeskTaskPhase.NeedsYou
    var expanded by rememberSaveable(stateKey) { mutableStateOf(true) }
    val now = rememberNow(startedAt != null)
    val ask = rememberAsk()
    val shape = EzerShapes.Card
    Column(
        Modifier.fillMaxWidth().padding(bottom = ReplyGap).testTag(key)
            .cardSurface(c, shape)
            .then(if (need != null) Modifier.border(1.dp, c.warnSolid, shape) else Modifier)
            .clip(shape),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(
                    enabled = steps.isNotEmpty(),
                    role = Role.Button,
                    onClickLabel = (if (expanded) S.chat.deskTrayCollapse else S.chat.deskTrayExpand),
                ) { expanded = !expanded }
                .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatusDot(phase, reduceMotion)
            Column(Modifier.weight(1f)) {
                Text(
                    title, style = EzerType.Value.copy(fontWeight = FontWeight.SemiBold),
                    color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    // The question itself stands in the card below, once is enough.
                    (if (need != null && onLine == null) deskPhaseStyle(phase).label else line) ?: steps.lastOrNull()?.text ?: S.chat.deskCardPreparing,
                    Modifier.padding(top = 1.dp).then(onLine?.let { Modifier.clickable(role = Role.Button, onClick = it) } ?: Modifier),
                    style = TrayText, color = if (waiting) c.warn else c.ink2,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            startedAt?.let { Text(ChatCopy.clock((now - it).coerceAtLeast(0L)), style = ClockText, color = c.ink3, maxLines = 1) }
            if (steps.isNotEmpty()) Icon(EzerIcons.Chevron, null, Modifier.size(16.dp).rotate(if (expanded) 90f else -90f), tint = c.ink3)
        }
        if (need != null) {
            Box(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp)) {
                CompositionLocalProvider(LocalNeedInline provides true) { need() }
            }
        }
        if (expanded && steps.isNotEmpty()) {
            val earlier = (steps.size - CARD_STEPS_SHOWN).coerceAtLeast(0)
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 6.dp)) {
                if (earlier > 0) {
                    Text(
                        S.chat.deskCardEarlier(count = earlier), Modifier.padding(start = 18.dp, bottom = 2.dp),
                        style = EzerType.Hint, color = c.ink3,
                    )
                }
                val shown = steps.takeLast(CARD_STEPS_SHOWN)
                shown.forEachIndexed { i, step ->
                    val last = i == shown.lastIndex
                    val kind = when {
                        !last -> StepKind.Done
                        waiting -> StepKind.Waiting
                        else -> StepKind.Current
                    }
                    DeskStepRow(step, startedAt, kind, last)
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = c.hair)
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                S.chat.deskTrayStop,
                Modifier.clip(EzerShapes.Pill).clickable(role = Role.Button) { ask(stopTaskQuestion(title), onStop) }.padding(vertical = 9.dp),
                style = TrayText, fontWeight = FontWeight.Medium, color = c.ink2,
            )
            if (onDetail != null) Text(
                S.chat.deskCardDetail,
                Modifier.clip(EzerShapes.Pill).clickable(role = Role.Button, onClick = onDetail).padding(vertical = 9.dp),
                style = TrayText, fontWeight = FontWeight.Medium, color = c.ink2,
            )
        }
    }
}

@Composable
internal fun TaskDoneRow(title: String, phase: DeskTaskPhase, key: String, onDetail: (() -> Unit)?) {
    val c = EzerTheme.colors
    val style = deskPhaseStyle(phase)
    val ok = phase == DeskTaskPhase.Done
    Row(
        Modifier.fillMaxWidth().padding(start = 2.dp, bottom = ReplyGap - 4.dp).testTag(key)
            .clip(EzerShapes.Chip).then(onDetail?.let { Modifier.clickable(role = Role.Button, onClick = it) } ?: Modifier)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(18.dp).background(c.fill, CircleShape), contentAlignment = Alignment.Center) {
            Icon(if (ok) EzerIcons.Check else EzerIcons.Close, null, Modifier.size(11.dp), tint = c.ink2)
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f, fill = false), style = TrayText, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(" · ${style.label}", style = TrayText, color = c.ink2, maxLines = 1)
        }
        if (onDetail != null) Text(S.chat.deskCardDetail, style = TrayText, color = c.ink2, maxLines = 1)
    }
}

internal fun deskActionSteps(
    activities: List<RunEvent.Activity>, toolLabel: (String) -> String, appLabel: (String) -> String,
): List<DeskStep> {
    if (activities.isEmpty()) return emptyList()
    val startedAt = activities.groupBy { it.step }.mapValues { (_, list) -> list.first().atMs }
    val ex = Exchange("", emptyList(), ExchangeStatus.Working, live = true, activities = activities)
    return ChatReduce.rows(ex, toolLabel, appLabel).map { DeskStep(it.title, startedAt[it.step] ?: 0L) }
}
