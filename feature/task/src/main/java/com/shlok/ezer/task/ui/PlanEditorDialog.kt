package com.shlok.ezer.task.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.shlok.ezer.core.engine.trigger.editedTrigger
import com.shlok.ezer.core.engine.trigger.formatPlanClock
import com.shlok.ezer.core.engine.trigger.formatPlanEditorTime
import com.shlok.ezer.core.engine.trigger.newPlanDraft
import com.shlok.ezer.core.engine.trigger.normalizedClockText
import com.shlok.ezer.core.engine.trigger.parsePlanEditorTime
import com.shlok.ezer.core.engine.trigger.planClockEntries
import com.shlok.ezer.core.engine.trigger.toPlanDraft
import com.shlok.ezer.core.engine.trigger.upcoming
import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.core.trigger.PlanExecutionWindow
import com.shlok.ezer.core.trigger.PlanValidationException
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.i18n.ClockFormat
import com.shlok.ezer.i18n.uiLocale
import com.shlok.ezer.settings.DeviceAccessSettings
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.task
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.FullPage
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.KeyboardDismissArea
import com.shlok.ezer.ui.components.PageBackground
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.TopBar
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.components.nameWhenEmpty
import com.shlok.ezer.ui.components.rememberLeave
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerSpace
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    asksFirst: Boolean = asksBeforeActing(original?.threadId ?: newThreadId),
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
                )
                Box(Modifier.weight(1f)) { KeyboardDismissArea {
                    Column(
                        Modifier.fillMaxWidth()
                            .verticalScroll(rememberScrollState())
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
                            },
                            tags = listOf("plan-editor-task", "plan-editor-reminder"),
                        )
                        Spacer(Modifier.height(EzerSpace.S12))
                        EzerTextField(
                            value = draft.content,
                            onValueChange = { draft = draft.copy(content = it) },
                            modifier = Modifier.fillMaxWidth().testTag("plan-editor-content").keepsKeyboard()
                                .nameWhenEmpty(draft.content, if (draft.reminder) S.task.plansContentReminder else S.task.plansContentTask),
                            label = { Text(if (draft.reminder) S.task.plansContentReminder else S.task.plansContentTask) },
                            placeholder = { Text(if (draft.reminder) S.task.plansContentReminderHint else S.task.plansContentTaskHint) },
                            minLines = 2,
                            maxLines = 6,
                        )
                        PlanWhen(
                            draft, PlanNow(nowMs, pickerZone, todayInZone, parsedFirst, clockEntries), use24Hour, locale,
                            onChange = { draft = it }, pick = { pickingTime = it }, pickDate = { pickingDate = true },
                        )
                        if (!draft.reminder) {
                            PlanPeopleField(draft, asksFirst) { draft = it }
                        }
                        Spacer(Modifier.height(EzerSpace.S12))
                        PlanMore(
                            draft, pickerZone, use24Hour, locale, started,
                            onChange = { draft = it }, pick = { pickingTime = it }, pickZone = { pickingZone = true },
                        )
                        Spacer(Modifier.height(24.dp))
                    }
                } }
                val problem = if (attempted && preview == null) {
                    (candidate.exceptionOrNull() as? PlanValidationException)?.reason?.let { planValidationText(it) } ?: S.design.opFailed
                } else null
                val next = preview?.let { upcoming(it, nowMs, 1).firstOrNull() }?.let { atMs ->
                    val at = Instant.ofEpochMilli(atMs).atZone(pickerZone)
                    val day = PlanTimeFormat.formatFriendlyDate(at.toLocalDate(), todayInZone, S.task.plansToday, S.task.plansTomorrow, locale)
                    S.task.plansNextIn(time = "$day ${ClockFormat.formatTime(at.toLocalTime(), use24Hour, locale)}", left = formatDuration(atMs - nowMs, locale))
                }
                SaveBar(next, problem) {
                    val saved = runCatching { editedTrigger(draft, original, newId, newThreadId, System.currentTimeMillis()) }
                    if (saved.isFailure) attempted = true else onSave(saved.getOrThrow())
                }
            }
        }
    } }
}

/** Always in sight: when the plan runs next or what is still wrong, and the button that saves it. */
@Composable
private fun SaveBar(next: String?, problem: String?, onSave: () -> Unit) {
    val c = EzerTheme.colors
    Column(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Hairline(start = 0.dp)
        Column(Modifier.widthIn(max = EzerTheme.dims.contentMax).fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 10.dp)) {
            (problem ?: next)?.let { line ->
                Text(
                    line, Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag(if (problem != null) "plan-editor-error" else "plan-editor-next"),
                    style = EzerType.Caption, color = if (problem != null) c.bad else c.ink2, textAlign = TextAlign.Center,
                )
            }
            EzerButton(S.design.save, onSave, Modifier.fillMaxWidth().testTag("plan-editor-save"), kind = ButtonKind.Primary, maxLines = 2)
        }
    }
}

@Composable
private fun asksBeforeActing(threadId: String): Boolean {
    val context = LocalContext.current
    return remember(context, threadId) { com.shlok.ezer.chat.approvalMode(context, threadId) == com.shlok.ezer.core.action.ApprovalMode.Ask }
}

@Composable
internal fun systemUses24Hour(): Boolean {
    val context = LocalContext.current
    return remember(context) { DateFormat.is24HourFormat(context) }
}
