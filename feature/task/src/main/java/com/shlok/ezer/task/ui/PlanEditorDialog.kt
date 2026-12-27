package com.shlok.ezer.task.ui

import com.shlok.ezer.ui.components.FullPage
import com.shlok.ezer.ui.components.rememberLeave
import com.shlok.ezer.i18n.ClockFormat
import com.shlok.ezer.ui.components.EzerTextField
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.shlok.ezer.core.trigger.ConditionNotify
import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.core.trigger.PlanExecutionWindow
import com.shlok.ezer.core.trigger.PlanRepeat
import com.shlok.ezer.core.engine.trigger.formatPlanClock
import com.shlok.ezer.core.trigger.PlanValidationException
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.engine.trigger.editedTrigger
import com.shlok.ezer.core.engine.trigger.formatPlanEditorTime
import com.shlok.ezer.core.engine.trigger.newPlanDraft
import com.shlok.ezer.core.engine.trigger.normalizedClockText
import com.shlok.ezer.core.engine.trigger.parsePlanEditorTime
import com.shlok.ezer.core.engine.trigger.planClockEntries
import com.shlok.ezer.core.engine.trigger.toPlanDraft
import com.shlok.ezer.core.engine.trigger.upcoming
import com.shlok.ezer.i18n.uiLocale
import com.shlok.ezer.settings.DeviceAccessSettings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.KeyboardDismissArea
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PageBackground
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.TopBar
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSpace
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.UUID
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.task

/** Full-screen schedule editor shared by new, copied, and edited plans. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanEditorDialog(
    original: TriggerDefinition?,
    newThreadId: String,
    onDismiss: () -> Unit,
    onSave: (TriggerDefinition) -> Unit,
    initialDraft: PlanDraft? = null,
    deviceAccess: DeviceAccessSettings? = null,
    
    use24Hour: Boolean = systemUses24Hour(),
) {
    val locale = uiLocale()
    LaunchedEffect(locale) { withContext(Dispatchers.Default) { PlanZoneIndex.get(locale) } }

    val newId = remember(original?.id) { original?.id ?: UUID.randomUUID().toString() }
    var draft by remember(original?.id) {
        mutableStateOf(original?.toPlanDraft() ?: initialDraft ?: newPlanDraft(System.currentTimeMillis()))
    }
    var attempted by remember(original?.id) { mutableStateOf(false) }
    var pickingDate by remember(original?.id) { mutableStateOf(false) }
    var pickingTime by remember(original?.id) { mutableStateOf<TimeTarget?>(null) }
    var pickingZone by remember(original?.id) { mutableStateOf(false) }
    var conditionExpanded by remember(original?.id) { mutableStateOf(draft.condition.isNotBlank()) }

    val started = remember(original?.id) { draft }
    val leave = rememberLeave(draft != started, onLeave = onDismiss)

    val nowMs = System.currentTimeMillis()
    val pickerZone = runCatching { ZoneId.of(draft.zone.trim()) }.getOrElse { ZoneId.systemDefault() }
    val todayInZone = Instant.ofEpochMilli(nowMs).atZone(pickerZone).toLocalDate()
    val parsedFirst = parsePlanEditorTime(draft.firstAt, pickerZone.id)
        ?: Instant.ofEpochMilli(nowMs).atZone(pickerZone).plusHours(1).withSecond(0).withNano(0).toLocalDateTime()
    val clockEntries = planClockEntries(draft.clock).orEmpty()
    val candidate = runCatching { editedTrigger(draft, original, newId, newThreadId, nowMs) }
    val preview = candidate.getOrNull()

    if (pickingDate) {
        PlanDatePickerDialog(
            initial = parsedFirst.toLocalDate(),
            onDismiss = { pickingDate = false },
            onPicked = { date ->
                pickingDate = false
                draft = draft.copy(firstAt = formatPlanEditorTime(LocalDateTime.of(date, parsedFirst.toLocalTime())))
            },
        )
    }
    pickingTime?.let { target ->
        PlanTimePickerDialog(
            initial = when (target) {
                is TimeTarget.FirstRun -> parsedFirst.toLocalTime()
                is TimeTarget.Clock -> target.index?.let { clockEntries.getOrNull(it) }
                    ?: clockEntries.lastOrNull()?.plusHours(1)
                    ?: LocalTime.of(9, 0)
                TimeTarget.WindowStart -> runCatching { LocalTime.parse(draft.windowStart.trim()) }.getOrNull() ?: LocalTime.of(22, 0)
                TimeTarget.WindowEnd -> runCatching { LocalTime.parse(draft.windowEnd.trim()) }.getOrNull() ?: LocalTime.of(2, 0)
            },
            title = S.task.plansPickTime,
            use24Hour = use24Hour,
            onDismiss = { pickingTime = null },
            onPicked = { time ->
                when (target) {
                    is TimeTarget.FirstRun ->
                        draft = draft.copy(firstAt = formatPlanEditorTime(LocalDateTime.of(target.date, time)))
                    is TimeTarget.Clock -> {
                        val updated = clockEntries.toMutableList()
                        val index = target.index
                        if (index != null && index in updated.indices) updated[index] = time else updated.add(time)
                        draft = draft.copy(clock = normalizedClockText(updated))
                    }
                    TimeTarget.WindowStart -> draft = draft.copy(windowStart = formatPlanClock(time))
                    TimeTarget.WindowEnd -> draft = draft.copy(windowEnd = formatPlanClock(time))
                }
                pickingTime = null
            },
        )
    }
    if (pickingZone) {
        PlanTimezonePickerDialog(
            currentZoneId = pickerZone.id,
            onDismiss = { pickingZone = false },
            onPicked = { zoneId ->
                draft = draft.copy(zone = zoneId, executionZone = if (draft.executionWindow == PlanExecutionWindow.Custom) zoneId else draft.executionZone)
                pickingZone = false
            },
        )
    }

    val title = when {
        original != null -> S.task.plansEditTitle
        initialDraft != null -> S.task.plansCopy
        else -> S.task.plansCreateTitle
    }

    Dialog(
        onDismissRequest = leave,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) { FullPage {
        PageBackground {
            Column(Modifier.fillMaxSize().imePadding()) {
                TopBar(
                    title = title,
                    left = EzerIcons.Close,
                    onLeft = leave,
                    leftLabel = S.design.cancel,
                    right = {
                        EzerButton(
                            S.design.save,
                            onClick = {
                                val saved = runCatching {
                                    editedTrigger(draft, original, newId, newThreadId, System.currentTimeMillis())
                                }
                                if (saved.isFailure) attempted = true
                                else onSave(saved.getOrThrow())
                            },
                            modifier = Modifier.testTag("plan-editor-save"),
                            kind = ButtonKind.Primary,
                            size = ButtonSize.Small,
                        )
                    },
                )
                KeyboardDismissArea {
                    Column(
                        Modifier.weight(1f).fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                            .padding(horizontal = EzerTheme.rowInset),
                    ) {
                        Spacer(Modifier.height(EzerSpace.S8))
                        SegmentedControl(
                            listOf(S.task.plansTaskMode, S.task.plansReminderMode),
                            if (draft.reminder) 1 else 0,
                            onSelect = { selected ->
                                val isReminder = selected == 1
                                draft = draft.copy(
                                    reminder = isReminder,
                                    condition = if (isReminder) "" else draft.condition,
                                    cooldownMinutes = if (isReminder) "" else draft.cooldownMinutes,
                                )
                                if (isReminder) conditionExpanded = false
                            },
                            tags = listOf("plan-editor-task", "plan-editor-reminder"),
                        )
                        Spacer(Modifier.height(EzerSpace.S12))
                        GroupCard {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                EzerTextField(
                                    value = draft.content,
                                    onValueChange = { draft = draft.copy(content = it) },
                                    modifier = Modifier.fillMaxWidth().testTag("plan-editor-content").keepsKeyboard(),
                                    label = { Text(if (draft.reminder) S.task.plansContentReminder else S.task.plansContentTask) },
                                    minLines = 2,
                                    maxLines = 5,
                                )
                            }
                        }

                        if (!draft.reminder) {
                            val editorContext = LocalContext.current
                            val asksFirst = remember { com.shlok.ezer.chat.approvalMode(editorContext, original?.threadId ?: newThreadId) == com.shlok.ezer.core.action.ApprovalMode.Ask }
                            PlanPeopleField(draft, asksFirst) { draft = it }
                        }
                        GroupLabel(S.task.plansTime)
                        GroupCard {
                            Column(Modifier.padding(14.dp)) {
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
                                        draft = draft.copy(
                                            repeat = repeat,
                                            weekdays = if (repeat == PlanRepeat.Weekly && draft.weekdays.isEmpty()) setOf(todayDay)
                                            else draft.weekdays,
                                        )
                                    },
                                    tags = listOf("plan-editor-once", "plan-editor-interval", "plan-editor-daily", "plan-editor-weekly"),
                                )
                                Spacer(Modifier.height(12.dp))

                                if (draft.repeat in setOf(PlanRepeat.Once, PlanRepeat.Interval)) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        PickerTapTile(
                                            icon = EzerIcons.Calendar,
                                            label = S.task.plansDate,
                                            value = PlanTimeFormat.formatFriendlyDate(
                                                parsedFirst.toLocalDate(),
                                                todayInZone,
                                                S.task.plansToday,
                                                S.task.plansTomorrow,
                                                locale,
                                            ),
                                            tag = "plan-editor-first-date-pick",
                                            modifier = Modifier.weight(1f),
                                            onClick = { pickingDate = true },
                                        )
                                        PickerTapTile(
                                            icon = EzerIcons.Clock,
                                            label = S.task.plansTime,
                                            value = ClockFormat.formatTime(parsedFirst.toLocalTime(), use24Hour, locale),
                                            tag = "plan-editor-first-time-pick",
                                            modifier = Modifier.weight(1f),
                                            onClick = { pickingTime = TimeTarget.FirstRun(parsedFirst.toLocalDate()) },
                                        )
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    QuickTimeChips(
                                        zone = pickerZone,
                                        use24Hour = use24Hour,
                                        locale = locale,
                                        onPick = { picked ->
                                            draft = draft.copy(firstAt = formatPlanEditorTime(picked))
                                        },
                                    )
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
                                                    draft = draft.copy(firstAt = formatPlanEditorTime(tomorrow))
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
                                            ) { draft = draft.copy(intervalMinutes = mins.toString()) }
                                        }
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    EzerTextField(
                                        value = draft.intervalMinutes,
                                        onValueChange = { draft = draft.copy(intervalMinutes = it) },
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
                                        onEdit = { pickingTime = TimeTarget.Clock(it) },
                                        onRemove = { index ->
                                            val updated = clockEntries.toMutableList().apply { removeAt(index) }
                                            draft = draft.copy(clock = normalizedClockText(updated))
                                        },
                                        onAdd = { pickingTime = TimeTarget.Clock(null) },
                                    )
                                }

                                if (draft.repeat == PlanRepeat.Weekly) {
                                    Spacer(Modifier.height(12.dp))
                                    ChipRow {
                                        (1..7).forEach { day ->
                                            Chip(
                                                DayOfWeek.of(day).getDisplayName(TextStyle.SHORT, locale),
                                                selected = day in draft.weekdays,
                                                tag = "plan-editor-weekday-$day",
                                            ) {
                                                draft = draft.copy(weekdays = draft.weekdays.toMutableSet().apply {
                                                    if (!add(day)) remove(day)
                                                })
                                            }
                                        }
                                    }
                                    ChipRow {
                                        listOf(
                                            S.task.plansEveryDay to setOf(1, 2, 3, 4, 5, 6, 7),
                                            S.task.plansWeekdaysWorkdays to setOf(1, 2, 3, 4, 5),
                                            S.task.plansWeekdaysWeekends to setOf(6, 7),
                                        ).forEach { (label, days) ->
                                            Chip(label, selected = draft.weekdays == days) { draft = draft.copy(weekdays = days) }
                                        }
                                    }
                                }
                            }
                        }

                        preview?.let { plan ->
                            upcoming(plan, nowMs, 1).firstOrNull()?.let { firstAtMs ->
                                val firstZdt = Instant.ofEpochMilli(firstAtMs).atZone(pickerZone)
                                val friendly = "${PlanTimeFormat.formatFriendlyDate(firstZdt.toLocalDate(), todayInZone, S.task.plansToday, S.task.plansTomorrow, locale)} ${ClockFormat.formatTime(firstZdt.toLocalTime(), use24Hour, locale)}"
                                Text(
                                    S.task.plansNextIn(time = friendly, left = formatDuration(firstAtMs - nowMs, locale)),
                                    Modifier.padding(start = 16.dp, top = 2.dp, bottom = 10.dp).testTag("plan-editor-next"),
                                    style = EzerType.Caption,
                                    color = EzerTheme.colors.ink2,
                                )
                            }
                        }

                        var callPreauthExpanded by remember(original) { mutableStateOf(draft.preauthorizedCallNumber.isNotBlank()) }
                        var moreOpen by remember(original?.id) {
                            mutableStateOf(conditionExpanded || callPreauthExpanded || draft.whenIdle ||
                                draft.executionWindow != PlanExecutionWindow.Anytime || pickerZone.id != ZoneId.systemDefault().id)
                        }
                        GroupCard {
                            ListRow(
                                icon = null,
                                title = S.task.plansMoreOptions,
                                subtitle = if (moreOpen) null else (if (draft.reminder) S.task.plansMoreSubReminder else S.task.plansMoreSub),
                                first = true,
                                onClick = { moreOpen = !moreOpen },
                                modifier = Modifier.testTag("plan-editor-more"),
                            ) { Icon(if (moreOpen) EzerIcons.Up else EzerIcons.Down, null, Modifier.size(18.dp), tint = EzerTheme.colors.ink3) }
                            if (moreOpen && !draft.reminder) {
                                val onConditionChange: (Boolean) -> Unit = { on ->
                                    conditionExpanded = on
                                    if (!on) draft = draft.copy(condition = "", cooldownMinutes = "")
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
                                    Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                                        EzerTextField(
                                            value = draft.condition,
                                            onValueChange = { draft = draft.copy(condition = it) },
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
                                                    draft = draft.copy(
                                                        notifyWhen = if (it == 0) ConditionNotify.BecomesMet else ConditionNotify.EachTimeMet,
                                                    )
                                                },
                                                tags = listOf("plan-editor-notify-change", "plan-editor-notify-each"),
                                            )
                                            Spacer(Modifier.height(10.dp))
                                            EzerTextField(
                                                value = draft.cooldownMinutes,
                                                onValueChange = { draft = draft.copy(cooldownMinutes = it) },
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
                                Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                                    SegmentedControl(
                                        windows.map {
                                            (when (it) {
                                                PlanExecutionWindow.Anytime -> S.task.plansWindowAnytime
                                                PlanExecutionWindow.DeepSeekOffPeak -> S.task.plansWindowOffPeak
                                                PlanExecutionWindow.Custom -> S.task.plansWindowCustom
                                            })
                                        },
                                        windows.indexOf(draft.executionWindow),
                                        onSelect = { draft = draft.copy(executionWindow = windows[it], executionZone = pickerZone.id) },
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
                                                onClick = { pickingTime = TimeTarget.WindowStart },
                                            )
                                            PickerTapTile(
                                                icon = EzerIcons.Clock, label = S.task.plansWindowTo, value = clockText(draft.windowEnd),
                                                tag = "plan-editor-window-end-pick", modifier = Modifier.weight(1f),
                                                onClick = { pickingTime = TimeTarget.WindowEnd },
                                            )
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        Text(S.task.plansWindowCustomHint(executionZone = draft.executionZone), style = EzerType.Caption, color = EzerTheme.colors.ink3)
                                    }
                                }
                            }
                            if (moreOpen) {
                                val zoneLabel = remember(pickerZone.id, locale) { zoneSummary(pickerZone.id, locale) }
                                ListRow(
                                    icon = null,
                                    title = S.task.plansTimezone,
                                    subtitle = zoneLabel,
                                    onClick = { pickingZone = true },
                                    modifier = Modifier.testTag("plan-editor-zone"),
                                ) { RowChevron() }
                                ListRow(
                                    icon = null,
                                    title = S.task.plansWhenIdle,
                                    subtitle = S.task.plansWhenIdleSub,
                                ) {
                                    EzerSwitch(draft.whenIdle, { draft = draft.copy(whenIdle = it) }, Modifier.testTag("plan-editor-idle"))
                                }
                            }
                            if (moreOpen && !draft.reminder) {
                                ListRow(
                                    icon = null,
                                    title = S.task.plansPreauthCallTitle,
                                    subtitle = S.task.plansPreauthCallSub,
                                ) {
                                    EzerSwitch(
                                        checked = callPreauthExpanded,
                                        onCheckedChange = { on ->
                                            callPreauthExpanded = on
                                            if (!on) draft = draft.copy(preauthorizedCallNumber = "")
                                        },
                                        modifier = Modifier.testTag("plan-editor-preauth-call-toggle"),
                                    )
                                }
                                if (callPreauthExpanded) {
                                    HorizontalDivider()
                                    InputRow(
                                        label = S.task.plansPreauthCallNumber,
                                        value = draft.preauthorizedCallNumber,
                                        onChange = { draft = draft.copy(preauthorizedCallNumber = it.take(32)) },
                                        placeholder = S.task.plansPreauthCallNumberHint,
                                        keyboard = KeyboardType.Phone,
                                        modifier = Modifier.testTag("plan-editor-preauth-call-number"),
                                    )
                                }
                            }
                        }
                        if (moreOpen && !draft.reminder && callPreauthExpanded) FooterNote(S.task.plansPreauthCallFoot)

                        if (attempted && preview == null) {
                            val reason = (candidate.exceptionOrNull() as? PlanValidationException)?.reason
                            Spacer(Modifier.height(EzerSpace.S8))
                            Text(
                                reason?.let { planValidationText(it) } ?: S.design.opFailed,
                                Modifier.testTag("plan-editor-error"),
                                style = EzerType.Caption,
                                color = EzerTheme.colors.bad,
                            )
                        }
                        Spacer(Modifier.height(48.dp))
                    }
                }
            }
        }
    } }
}

@Composable
internal fun systemUses24Hour(): Boolean {
    val context = LocalContext.current
    return remember(context) { DateFormat.is24HourFormat(context) }
}
