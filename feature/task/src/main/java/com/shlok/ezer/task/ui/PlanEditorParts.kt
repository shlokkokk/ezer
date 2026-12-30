package com.shlok.ezer.task.ui

import com.shlok.ezer.i18n.ClockFormat
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.icu.util.ULocale
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.trigger.PlanValidation
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.task

internal sealed interface TimeTarget {
    data class FirstRun(val date: LocalDate) : TimeTarget
    data class Clock(val index: Int?) : TimeTarget
    data object WindowStart : TimeTarget
    data object WindowEnd : TimeTarget
}

internal fun formatDuration(deltaMs: Long, locale: Locale): String {
    val parts = PlanTimeFormat.durationParts(deltaMs)
    val measures = buildList {
        if (parts.days > 0) add(Measure(parts.days, MeasureUnit.DAY))
        if (parts.hours > 0) add(Measure(parts.hours, MeasureUnit.HOUR))
        if (parts.minutes > 0 || isEmpty()) add(Measure(parts.minutes, MeasureUnit.MINUTE))
    }
    return MeasureFormat.getInstance(ULocale.forLocale(locale), MeasureFormat.FormatWidth.SHORT)
        .formatMeasures(*measures.toTypedArray())
}

@Composable
internal fun PickerTapTile(
    icon: ImageVector,
    label: String,
    value: String,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val c = EzerTheme.colors
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(EzerShapes.Card)
            .background(c.fill)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = c.ink2)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(label, style = EzerType.Caption, color = c.ink3)
            Text(value, style = EzerType.Body, fontWeight = FontWeight.Medium, color = c.ink)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChipRow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
internal fun Chip(text: String, selected: Boolean = false, tag: String? = null, onClick: () -> Unit) {
    EzerButton(
        text, onClick,
        modifier = Modifier.minimumInteractiveComponentSize().then(if (tag != null) Modifier.testTag(tag) else Modifier),
        kind = if (selected) ButtonKind.Primary else ButtonKind.Tonal,
        size = ButtonSize.Small,
    )
}

@Composable
internal fun QuickTimeChips(zone: ZoneId, use24Hour: Boolean, locale: Locale, onPick: (LocalDateTime) -> Unit) {
    fun now() = Instant.now().atZone(zone).withSecond(0).withNano(0)
    val tonight = LocalTime.of(21, 0)
    val morning = LocalTime.of(9, 0)
    val showTonight = now().toLocalTime().isBefore(tonight)
    ChipRow {
        Chip(S.task.plansQuickIn(time = formatDuration(15 * 60_000L, locale)), tag = "plan-quick-15m") {
            onPick(now().plusMinutes(15).toLocalDateTime())
        }
        Chip(S.task.plansQuickIn(time = formatDuration(60 * 60_000L, locale)), tag = "plan-quick-1h") {
            onPick(now().plusHours(1).toLocalDateTime())
        }
        if (showTonight) {
            Chip(S.task.plansQuickTonight(time = ClockFormat.formatTime(tonight, use24Hour, locale)), tag = "plan-quick-tonight") {
                val at = now()
                val day = if (at.toLocalTime().isBefore(tonight)) at.toLocalDate() else at.toLocalDate().plusDays(1)
                onPick(day.atTime(tonight))
            }
        }
        Chip(S.task.plansQuickTomorrowMorning(time = ClockFormat.formatTime(morning, use24Hour, locale)), tag = "plan-quick-tomorrow") {
            onPick(now().toLocalDate().plusDays(1).atTime(morning))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClockChips(
    entries: List<LocalTime>,
    use24Hour: Boolean,
    locale: Locale,
    onEdit: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onAdd: () -> Unit,
) {
    val c = EzerTheme.colors
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        entries.forEachIndexed { index, time ->
            Row(
                Modifier.heightIn(min = 52.dp).height(IntrinsicSize.Min).clip(EzerShapes.Card).background(c.fill),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.fillMaxHeight().clickable(role = Role.Button) { onEdit(index) }
                        .padding(start = 14.dp, end = 4.dp).testTag("plan-editor-clock-$index"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(EzerIcons.Clock, null, Modifier.size(14.dp), tint = c.ink3)
                    Spacer(Modifier.width(6.dp))
                    Text(ClockFormat.formatTime(time, use24Hour, locale), style = EzerType.Heading, color = c.ink)
                }
                Box(
                    Modifier.fillMaxHeight().width(48.dp).clickable(role = Role.Button) { onRemove(index) }
                        .testTag("plan-editor-clock-remove-$index"),
                    contentAlignment = Alignment.Center,
                ) { Icon(EzerIcons.Close, S.task.plansRemoveTime, Modifier.size(14.dp), tint = c.ink3) }
            }
        }
        Box(Modifier.heightIn(min = 52.dp), contentAlignment = Alignment.Center) {
            EzerButton(
                "+ " + S.task.plansAddTime,
                onAdd,
                modifier = Modifier.testTag("plan-editor-clock-add"),
                kind = ButtonKind.Tonal,
                size = ButtonSize.Small,
            )
        }
    }
}

@Composable
internal fun planValidationText(reason: PlanValidation): String = (when (reason) {
    PlanValidation.MissingContent -> S.task.plansErrorContent
    PlanValidation.ContentTooLong -> S.task.plansErrorContentLong
    PlanValidation.ConditionTooLong -> S.task.plansErrorConditionLong
    PlanValidation.ReminderWithCondition -> S.task.plansErrorReminderCondition
    PlanValidation.InvalidFirstTime -> S.task.plansErrorTime
    PlanValidation.TimeNotFuture -> S.task.plansNeedFuture
    PlanValidation.InvalidInterval -> S.task.plansErrorInterval
    PlanValidation.InvalidClock -> S.task.plansErrorClock
    PlanValidation.InvalidZone -> S.task.plansErrorZone
    PlanValidation.InvalidWeekdays -> S.task.plansErrorWeekdays
    PlanValidation.InvalidCooldown -> S.task.plansErrorCooldown
    PlanValidation.InvalidExecutionWindow -> S.task.plansErrorWindow
    PlanValidation.InvalidCallNumber -> S.task.plansPreauthCallInvalid
})
