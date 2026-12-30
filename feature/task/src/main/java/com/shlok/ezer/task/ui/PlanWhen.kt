package com.shlok.ezer.task.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.core.engine.trigger.formatPlanEditorTime
import com.shlok.ezer.core.engine.trigger.normalizedClockText
import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.core.trigger.PlanRepeat
import com.shlok.ezer.i18n.ClockFormat
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.task
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.RollingText
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/** When the plan runs: how often, then the time itself, large enough to be read at a glance. */
@Composable
internal fun PlanWhen(
    draft: PlanDraft, now: PlanNow, use24Hour: Boolean, locale: Locale,
    onChange: (PlanDraft) -> Unit, pick: (TimeTarget) -> Unit, pickDate: () -> Unit,
) {
    val (nowMs, pickerZone, todayInZone, parsedFirst, clockEntries) = now
    GroupLabel(S.task.plansWhen)
    GroupCard {
        Column(Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 8.dp)) {
            SegmentedControl(
                listOf(
                    S.task.plansOnce,
                    S.task.plansRepeatInterval,
                    S.task.plansEveryDay,
                    S.task.plansRepeatWeekly,
                ),
                draft.repeat.ordinal,
                onSelect = { selected ->
                    val repeat = PlanRepeat.entries[selected]
                    val todayDay = Instant.now().atZone(pickerZone).dayOfWeek.value
                    onChange(draft.copy(
                        repeat = repeat,
                        weekdays = if (repeat == PlanRepeat.Weekly && draft.weekdays.isEmpty()) setOf(todayDay)
                        else draft.weekdays,
                    ))
                },
                tags = listOf("plan-editor-once", "plan-editor-interval", "plan-editor-daily", "plan-editor-weekly"),
            )
            Spacer(Modifier.height(12.dp))

            if (draft.repeat in setOf(PlanRepeat.Once, PlanRepeat.Interval)) {
                StartBoard(
                    time = parsedFirst.toLocalTime(),
                    date = PlanTimeFormat.formatFriendlyDate(parsedFirst.toLocalDate(), todayInZone, S.task.plansToday, S.task.plansTomorrow, locale),
                    use24Hour = use24Hour, locale = locale,
                    onTime = { pick(TimeTarget.FirstRun(parsedFirst.toLocalDate())) }, onDate = pickDate,
                )
                Spacer(Modifier.height(10.dp))
                QuickTimeChips(pickerZone, use24Hour, locale) { onChange(draft.copy(firstAt = formatPlanEditorTime(it))) }
                val firstAtMs = parsedFirst.atZone(pickerZone).toInstant().toEpochMilli()
                if (draft.repeat == PlanRepeat.Once && firstAtMs <= nowMs) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(EzerShapes.Tile)
                            .background(EzerTheme.colors.warn.copy(alpha = 0.12f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            S.task.plansTimePastHint,
                            style = EzerType.Caption,
                            color = EzerTheme.colors.warn,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            modifier = Modifier.testTag("plan-editor-use-tomorrow"),
                            onClick = {
                                val tomorrow = LocalDateTime.of(todayInZone.plusDays(1), parsedFirst.toLocalTime())
                                onChange(draft.copy(firstAt = formatPlanEditorTime(tomorrow)))
                            },
                        ) { Text(S.task.plansUseTomorrow) }
                    }
                }
            }

            if (draft.repeat == PlanRepeat.Interval) {
                Spacer(Modifier.height(12.dp))
                ChipRow {
                    listOf(15, 30, 60, 120, 360).forEach { mins ->
                        Chip(
                            formatDuration(mins * 60_000L, locale),
                            selected = draft.intervalMinutes.trim() == mins.toString(),
                            tag = "plan-editor-interval-$mins",
                        ) { onChange(draft.copy(intervalMinutes = mins.toString())) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                EzerTextField(
                    value = draft.intervalMinutes,
                    onValueChange = { onChange(draft.copy(intervalMinutes = it)) },
                    modifier = Modifier.fillMaxWidth().testTag("plan-editor-interval-minutes").keepsKeyboard(),
                    label = { Text(S.task.plansIntervalMinutes) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }

            if (draft.repeat in setOf(PlanRepeat.Daily, PlanRepeat.Weekly)) {
                ClockChips(
                    entries = clockEntries,
                    use24Hour = use24Hour,
                    locale = locale,
                    onEdit = { pick(TimeTarget.Clock(it)) },
                    onRemove = { index ->
                        val updated = clockEntries.toMutableList().apply { removeAt(index) }
                        onChange(draft.copy(clock = normalizedClockText(updated)))
                    },
                    onAdd = { pick(TimeTarget.Clock(null)) },
                )
            }

            if (draft.repeat == PlanRepeat.Weekly) {
                Spacer(Modifier.height(12.dp))
                WeekdayRow(draft.weekdays, locale) { day ->
                    onChange(draft.copy(weekdays = if (day in draft.weekdays) draft.weekdays - day else draft.weekdays + day))
                }
                Spacer(Modifier.height(6.dp))
                ChipRow {
                    listOf(
                        S.task.plansEveryDay to setOf(1, 2, 3, 4, 5, 6, 7),
                        S.task.plansWeekdaysWorkdays to setOf(1, 2, 3, 4, 5),
                        S.task.plansWeekdaysWeekends to setOf(6, 7),
                    ).forEach { (label, days) ->
                        Chip(label, selected = draft.weekdays == days) { onChange(draft.copy(weekdays = days)) }
                    }
                }
            }
        }
    }
}

/** What the editor reads out of a draft before it draws it. */
internal data class PlanNow(val nowMs: Long, val zone: ZoneId, val today: LocalDate, val first: LocalDateTime, val clocks: List<LocalTime>)

/** The first run: the time rolls to a new one, below it stands the day. Both open their picker. */
@Composable
private fun StartBoard(time: LocalTime, date: String, use24Hour: Boolean, locale: Locale, onTime: () -> Unit, onDate: () -> Unit) {
    val c = EzerTheme.colors
    Column(Modifier.fillMaxWidth().clip(EzerShapes.Card).background(c.fill)) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = S.task.plansPickTime, onClick = onTime).testTag("plan-editor-first-time-pick")
                .padding(horizontal = EzerTheme.rowInset, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                RollingText(ClockFormat.formatTime(time, use24Hour, locale), time.toSecondOfDay().toLong(), EzerType.LargeTitle.copy(fontSize = BOARD_TIME), c.ink)
            }
            RowChevron()
        }
        Hairline(start = EzerTheme.rowInset)
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onDate).testTag("plan-editor-first-date-pick")
                .heightIn(min = 48.dp).padding(horizontal = EzerTheme.rowInset, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(EzerIcons.Calendar, S.task.plansDate, Modifier.size(18.dp), tint = c.ink2)
            Text(date, Modifier.weight(1f), style = EzerType.Body, color = c.ink)
            RowChevron()
        }
    }
}

/** The size of the time a plan is about. */
internal val BOARD_TIME = 40.sp

/** The seven days as one row of circles, beginning with the day the week begins with here. */
@Composable
private fun WeekdayRow(chosen: Set<Int>, locale: Locale, onDay: (Int) -> Unit) {
    val c = EzerTheme.colors
    val start = remember(locale) { WeekFields.of(locale).firstDayOfWeek }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for (i in 0L..6L) {
            val day = start.plus(i)
            val on = day.value in chosen
            val fill by animateColorAsState(if (on) c.ink else c.fill, EzerMotion.switch(EzerTheme.reduceMotion), label = "weekday")
            val name = day.getDisplayName(TextStyle.FULL, locale)
            // The whole seventh of the row takes the tap, the circle is only what one sees.
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).toggleable(on, role = Role.Checkbox) { onDay(day.value) }
                    .testTag("plan-editor-weekday-${day.value}").semantics { contentDescription = name },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.padding(2.dp).widthIn(max = 44.dp).fillMaxWidth().aspectRatio(1f).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
                    Text(day.getDisplayName(TextStyle.NARROW, locale), Modifier.clearAndSetSemantics {}, style = EzerType.BodyStrong, color = if (on) c.surface else c.ink2, maxLines = 1)
                }
            }
        }
    }
}
