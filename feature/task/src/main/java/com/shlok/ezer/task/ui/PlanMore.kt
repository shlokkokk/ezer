package com.shlok.ezer.task.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.trigger.ConditionNotify
import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.core.trigger.PlanExecutionWindow
import com.shlok.ezer.i18n.ClockFormat
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.task
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.FoldRow
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

/** What few plans need. It opens in place and is scrolled to. */
@Composable
internal fun PlanMore(
    draft: PlanDraft, pickerZone: ZoneId, use24Hour: Boolean, locale: Locale, started: PlanDraft,
    onChange: (PlanDraft) -> Unit, pick: (TimeTarget) -> Unit, pickZone: () -> Unit,
) {
    var conditionExpanded by remember(started, draft.reminder) { mutableStateOf(!draft.reminder && draft.condition.isNotBlank()) }
    var open by remember(started) {
        mutableStateOf(conditionExpanded || draft.whenIdle || draft.executionWindow != PlanExecutionWindow.Anytime || pickerZone.id != ZoneId.systemDefault().id)
    }
    GroupCard {
        FoldRow(
            S.task.plansMoreOptions, open, { open = !open }, first = true, headerModifier = Modifier.testTag("plan-editor-more"),
            subtitle = if (open) null else if (draft.reminder) S.task.plansMoreSubReminder else S.task.plansMoreSub,
        ) {
            if (!draft.reminder) {
                val onConditionChange: (Boolean) -> Unit = { on ->
                    conditionExpanded = on
                    if (!on) onChange(draft.copy(condition = "", cooldownMinutes = ""))
                }
                ListRow(
                    icon = null,
                    title = S.task.plansSmartCondition,
                    subtitle = S.task.plansConditionPlaceholder,
                ) {
                    EzerSwitch(
                        checked = conditionExpanded,
                        onCheckedChange = onConditionChange,
                        modifier = Modifier.testTag("plan-editor-condition-toggle"),
                    )
                }
                AnimatedVisibility(conditionExpanded) {
                    Column(Modifier.padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 14.dp)) {
                        EzerTextField(
                            value = draft.condition,
                            onValueChange = { onChange(draft.copy(condition = it)) },
                            modifier = Modifier.fillMaxWidth().testTag("plan-editor-condition").keepsKeyboard(),
                            label = { Text(S.task.plansConditionOptional) },
                            placeholder = { Text(S.task.plansConditionPlaceholder) },
                            minLines = 2,
                            maxLines = 4,
                        )
                        if (draft.condition.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            SegmentedControl(
                                listOf(S.task.plansNotifyChange, S.task.plansNotifyEach),
                                if (draft.notifyWhen == ConditionNotify.BecomesMet) 0 else 1,
                                onSelect = {
                                    onChange(draft.copy(
                                        notifyWhen = if (it == 0) ConditionNotify.BecomesMet else ConditionNotify.EachTimeMet,
                                    ))
                                },
                                tags = listOf("plan-editor-notify-change", "plan-editor-notify-each"),
                            )
                            Spacer(Modifier.height(10.dp))
                            EzerTextField(
                                value = draft.cooldownMinutes,
                                onValueChange = { onChange(draft.copy(cooldownMinutes = it)) },
                                modifier = Modifier.fillMaxWidth().testTag("plan-editor-cooldown").keepsKeyboard(),
                                label = { Text(S.task.plansCooldownMinutes) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                        }
                    }
                }
                val legacyOffPeak = draft.executionWindow == PlanExecutionWindow.DeepSeekOffPeak
                val windows = listOfNotNull(
                    PlanExecutionWindow.Anytime,
                    PlanExecutionWindow.DeepSeekOffPeak.takeIf { legacyOffPeak },
                    PlanExecutionWindow.Custom,
                )
                ListRow(icon = null, title = S.task.plansExecutionWindow)
                Column(Modifier.padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 14.dp)) {
                    SegmentedControl(
                        windows.map {
                            (when (it) {
                                PlanExecutionWindow.Anytime -> S.task.plansWindowAnytime
                                PlanExecutionWindow.DeepSeekOffPeak -> S.task.plansWindowOffPeak
                                PlanExecutionWindow.Custom -> S.task.plansWindowCustom
                            })
                        },
                        windows.indexOf(draft.executionWindow),
                        onSelect = { onChange(draft.copy(executionWindow = windows[it], executionZone = pickerZone.id)) },
                        tags = windows.map {
                            when (it) {
                                PlanExecutionWindow.Anytime -> "plan-editor-window-anytime"
                                PlanExecutionWindow.DeepSeekOffPeak -> "plan-editor-window-off-peak"
                                PlanExecutionWindow.Custom -> "plan-editor-window-custom"
                            }
                        },
                    )
                    if (draft.executionWindow == PlanExecutionWindow.Custom) {
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            fun clockText(text: String) = runCatching { ClockFormat.formatTime(LocalTime.parse(text.trim()), use24Hour, locale) }.getOrDefault(text)
                            PickerTapTile(
                                icon = EzerIcons.Clock, label = S.task.plansWindowFrom, value = clockText(draft.windowStart),
                                tag = "plan-editor-window-start-pick", modifier = Modifier.weight(1f),
                                onClick = { pick(TimeTarget.WindowStart) },
                            )
                            PickerTapTile(
                                icon = EzerIcons.Clock, label = S.task.plansWindowTo, value = clockText(draft.windowEnd),
                                tag = "plan-editor-window-end-pick", modifier = Modifier.weight(1f),
                                onClick = { pick(TimeTarget.WindowEnd) },
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(S.task.plansWindowCustomHint(executionZone = draft.executionZone), style = EzerType.Caption, color = EzerTheme.colors.ink3)
                    }
                }
            }
            val zoneLabel = remember(pickerZone.id, locale) { zoneSummary(pickerZone.id, locale) }
            ListRow(
                icon = null,
                title = S.task.plansTimezone,
                subtitle = zoneLabel,
                onClick = { pickZone() },
                modifier = Modifier.testTag("plan-editor-zone"),
            ) { RowChevron() }
            ListRow(
                icon = null,
                title = S.task.plansWhenIdle,
                subtitle = S.task.plansWhenIdleSub,
            ) {
                EzerSwitch(draft.whenIdle, { onChange(draft.copy(whenIdle = it)) }, Modifier.testTag("plan-editor-idle"))
            }
        }
    }
}
