package com.shlok.ezer.chat.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.feature.chat.R
import com.shlok.ezer.core.frontdesk.DeskStep
import com.shlok.ezer.core.frontdesk.DeskTaskPhase
import com.shlok.ezer.core.frontdesk.DeskTaskView
import com.shlok.ezer.ui.components.GlassBackdrop
import com.shlok.ezer.ui.components.GlassSurface
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

internal fun trayOrder(tasks: List<DeskTaskView>): List<DeskTaskView> =
    tasks.filter { it.inProgress }.sortedWith(
        compareBy<DeskTaskView> {
            when (it.state) {
                DeskTaskPhase.NeedsYou -> 0
                DeskTaskPhase.Running -> 1
                else -> 2
            }
        }.thenByDescending { it.updatedAt },
    )

@Composable
internal fun DeskPill(hidden: List<DeskTaskView>, reduceMotion: Boolean, backdrop: GlassBackdrop?, onOpen: (String) -> Unit) {
    val active = trayOrder(hidden)
    if (active.isEmpty()) return
    val c = EzerTheme.colors
    val head = active.first()
    val waiting = active.count { it.state == DeskTaskPhase.NeedsYou }
    val now = rememberNow(head.startedAt != null)
    Box(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentAlignment = Alignment.Center) {
        GlassSurface(Modifier.testTag("desk-pill"), backdrop, EzerShapes.Pill) {
            Row(
                Modifier.clip(EzerShapes.Pill).clickable(role = Role.Button) { onOpen(head.taskId) }
                    .height(38.dp).padding(start = 14.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusDot(head.state, reduceMotion)
                if (active.size > 1) {
                    Text(stringResource(R.string.desk_pill_many, active.size), style = TrayText, fontWeight = FontWeight.Medium, color = c.ink, maxLines = 1)
                    if (waiting > 0) Text(stringResource(R.string.desk_pill_waiting, waiting), style = TrayText, color = c.warn, maxLines = 1)
                } else {
                    Text(
                        head.title, Modifier.widthIn(max = 140.dp), style = TrayText, fontWeight = FontWeight.Medium, color = c.ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        currentStep(head), Modifier.widthIn(max = 150.dp), style = TrayText,
                        color = if (head.state == DeskTaskPhase.NeedsYou) c.warn else c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    head.startedAt?.let { Text(ChatCopy.clock((now - it).coerceAtLeast(0L)), style = ClockText, color = c.ink3, maxLines = 1) }
                }
                Icon(EzerIcons.Chevron, null, Modifier.size(14.dp), tint = c.ink3)
            }
        }
    }
}

@Composable
internal fun rememberNow(ticking: Boolean): Long {
    val now by produceState(System.currentTimeMillis(), ticking) {
        while (ticking) {
            value = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000)
        }
    }
    return now
}

internal val TrayText = EzerType.Caption.copy(fontSize = 13.sp, lineHeight = 18.sp)

@Composable
internal fun currentStep(view: DeskTaskView): String =
    view.line ?: view.steps.lastOrNull()?.text ?: deskPhaseStyle(view).label

internal enum class StepKind { Done, Current, Waiting }

@Composable
internal fun DeskStepRow(step: DeskStep, startedAt: Long?, kind: StepKind, last: Boolean) {
    val c = EzerTheme.colors
    val (dot, halo, ink) = when (kind) {
        StepKind.Done -> Triple(c.ink3.copy(alpha = 0.55f), Color.Transparent, c.ink2)
        StepKind.Current -> Triple(c.ink, Color.Transparent, c.ink)
        StepKind.Waiting -> Triple(c.warnSolid, c.warnSoft, c.warn)
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(top = 3.dp, bottom = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.width(8.dp).fillMaxHeight().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(7.dp).drawBehind { if (halo != Color.Transparent) drawCircle(halo, radius = size.minDimension / 2 + 3.dp.toPx()) }
                    .background(dot, CircleShape),
            )
            if (!last) {
                Spacer(Modifier.height(4.dp))
                Box(Modifier.width(1.dp).weight(1f).background(c.hair))
            }
        }
        Text(step.text, Modifier.weight(1f), style = TrayText, color = ink)
        startedAt?.let {
            Text(ChatCopy.clock((step.atMs - it).coerceAtLeast(0L)), style = ClockText.copy(fontSize = 11.5.sp, lineHeight = 18.sp), color = c.ink3)
        }
    }
}

@Composable
internal fun StatusDot(phase: DeskTaskPhase, reduceMotion: Boolean) {
    val c = EzerTheme.colors
    val color = when (phase) {
        DeskTaskPhase.NeedsYou -> c.warnSolid
        DeskTaskPhase.Running -> c.ink
        else -> c.ink3
    }
    val t = if (reduceMotion || phase == DeskTaskPhase.Queued) 0f else {
        val spec = if (phase == DeskTaskPhase.Running) infiniteRepeatable<Float>(tween(1600, easing = LinearEasing))
        else infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse)
        rememberInfiniteTransition(label = "tray-dot").animateFloat(0f, 1f, spec, label = "tray-dot-t").value
    }
    Box(
        Modifier.size(8.dp).drawBehind {
            val r = size.minDimension / 2
            when {
                reduceMotion -> Unit
                phase == DeskTaskPhase.Running -> drawCircle(
                    color.copy(alpha = 0.7f * (1f - t)), radius = (r + 4.dp.toPx()) * (0.5f + 0.9f * t), style = Stroke(2.dp.toPx()),
                )
                phase == DeskTaskPhase.NeedsYou -> drawCircle(color.copy(alpha = 0.25f - 0.2f * t), radius = (r + 4.dp.toPx()) * (1f + 0.3f * t))
            }
        }.background(color, CircleShape),
    )
}
