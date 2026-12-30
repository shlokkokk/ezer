package com.shlok.ezer.task.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.shlok.ezer.contracts.ConversationOps
import com.shlok.ezer.core.engine.trigger.canToggle
import com.shlok.ezer.core.engine.trigger.toCopyPlanDraft
import com.shlok.ezer.core.engine.trigger.upcoming
import com.shlok.ezer.core.trigger.CONDITION_COOLDOWN
import com.shlok.ezer.core.trigger.CONDITION_NOT_MET
import com.shlok.ezer.core.trigger.CONDITION_PLAN_DISABLED
import com.shlok.ezer.core.trigger.CONDITION_PLAN_EDITED
import com.shlok.ezer.core.trigger.ConditionNotify
import com.shlok.ezer.core.trigger.PlanValidation
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState
import com.shlok.ezer.core.trigger.clockProblem
import com.shlok.ezer.i18n.ClockFormat
import com.shlok.ezer.i18n.uiLocale
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.task
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.task.TriggerRuntime
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.BarIconButton
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.ui.components.SubPage
import com.shlok.ezer.ui.components.named
import com.shlok.ezer.ui.components.pressScale
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.hourColor
import com.shlok.ezer.ui.theme.hourGround
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.delay

@Composable
fun PlansScreen(
    context: Context, onBack: () -> Unit, onOpenConversation: (String) -> Unit,
    
    onOpenScreenOff: () -> Unit = {},
) {
    BackHandler(onBack = onBack)
    var snapshot by remember { mutableStateOf(TriggerRuntime.snapshot(context)) }
    var creating by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<TriggerDefinition?>(null) }
    var copying by remember { mutableStateOf<TriggerDefinition?>(null) }
    var deleting by remember { mutableStateOf<TriggerDefinition?>(null) }
    var acting by remember { mutableStateOf<TriggerDefinition?>(null) }
    var viewingHistory by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val deviceAccess = remember(context) {
        com.shlok.ezer.settings.DeviceAccessSettings.ofOrNull(context)
    }
    LifecycleResumeEffect(Unit) {
        snapshot = TriggerRuntime.snapshot(context)
        onPauseOrDispose {}
    }
    fun refresh() { snapshot = TriggerRuntime.snapshot(context) }
    LaunchedEffect(Unit) {
        val runs = PlanRunsInFlight()
        while (true) {
            delay(PLAN_POLL_MS)
            if (runs.check(snapshot, System.currentTimeMillis())) refresh()
        }
    }
    fun act(block: () -> Unit = {}): Boolean =
        runCatching { block(); refresh(); error = null }
            .onFailure { error = it.message ?: S.design.opFailed }
            .isSuccess

    val nowMs = System.currentTimeMillis()
    val sorted = snapshot.triggers.sortedBy { it.nextAtMs }
    val on = sorted.filter { planSection(it, snapshot.windows, nowMs) == PlanSection.Running }
    val off = sorted.filter { planSection(it, snapshot.windows, nowMs) != PlanSection.Running }
    val miniAppNames = remember(snapshot) { miniAppNames(context, snapshot.triggers) }
    val feedTitles = remember(snapshot) { feedPlanTitles(context, snapshot.triggers) }

    SubPage(
        S.design.drawerPlans, onBack,
        right = {
            BarIconButton(EzerIcons.Plus, S.task.plansAdd, {
                creating = ConversationOps.of(context).newConversation()
            })
        },
    ) {
        error?.let { Text(it, Modifier.padding(bottom = 8.dp), style = EzerType.Caption, color = EzerTheme.colors.bad) }
        PlanList(
            on, off, snapshot.windows, nowMs, name = { feedTitles[it.id] ?: it.reminderText ?: it.goal }, miniApp = { it.miniappId?.let { id -> miniAppNames[id] ?: id } },
            onOpen = { acting = it }, onToggle = { plan, enabled -> act { TriggerRuntime.setEnabled(context, plan.id, enabled) } },
            onNew = { creating = ConversationOps.of(context).newConversation() },
        )
        if (deviceAccess != null) ScreenOffSummaryRow(deviceAccess, onOpenScreenOff)
        if (snapshot.triggers.isNotEmpty()) FooterNote(S.task.plansFooter)
    }

    acting?.let { plan ->
        ActionSheet(
            feedTitles[plan.id] ?: plan.reminderText ?: plan.goal,
            listOf(
                SheetAction(S.task.plansOpenChat) { onOpenConversation(plan.threadId) },
                SheetAction(S.task.plansRunHistory) {
                    if (act()) viewingHistory = plan.id
                },
                SheetAction(S.task.plansRunNow) {
                    if (act { TriggerRuntime.runNow(context, plan.id) }) {
                        context.showNotice(S.task.plansStartedToast)
                    }
                },
                SheetAction(S.task.plansEditTime) { editing = plan },
                SheetAction(S.task.plansCopy) { copying = plan },
                SheetAction(S.platform.confirmDelete, destructive = true) { deleting = plan },
            ),
            onDismiss = { acting = null },
        )
    }

    viewingHistory?.let { id ->
        PlanRunHistoryDialog(snapshot, id, onDismiss = { viewingHistory = null })
    }

    creating?.let { threadId ->
        PlanEditorDialog(
            original = null,
            newThreadId = threadId,
            onDismiss = { creating = null },
            onSave = { plan ->
                if (act { TriggerRuntime.schedule(context, plan) }) creating = null
            },
            deviceAccess = deviceAccess,
        )
    }

    copying?.let { plan ->
        val draft = remember(plan.id) { plan.toCopyPlanDraft(System.currentTimeMillis()) }
        PlanEditorDialog(
            original = null,
            newThreadId = plan.threadId,
            onDismiss = { copying = null },
            onSave = { copy ->
                if (act { TriggerRuntime.schedule(context, copy) }) copying = null
            },
            initialDraft = draft,
            deviceAccess = deviceAccess,
        )
    }

    editing?.let { plan ->
        PlanEditorDialog(
            original = plan,
            newThreadId = plan.threadId,
            onDismiss = { editing = null },
            onSave = { updated ->
                if (act { TriggerRuntime.schedule(context, updated, original = plan) }) editing = null
            },
            deviceAccess = deviceAccess,
        )
    }
    deleting?.let { plan ->
        EzerDialog(onDismissRequest = { deleting = null }, title = { Text(S.task.plansDeleteTitle(task = (feedTitles[plan.id] ?: plan.goal).named())) },
            text = { Text(S.task.plansDeleteBody) },
            confirmButton = { TextButton(onClick = { act { TriggerRuntime.remove(context, plan.id) }; deleting = null }) {
                Text(S.platform.confirmDelete, color = EzerTheme.colors.bad)
            } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text(S.design.cancel) } })
    }
}

@Composable
private fun PlanRunHistoryDialog(snapshot: TriggerSnapshot, planId: String, onDismiss: () -> Unit) {
    val windows = remember(snapshot, planId) { snapshot.recentWindows(planId, 10) }
    val is24Hour = systemUses24Hour()
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.task.plansRunHistory) },
        text = {
            if (windows.isEmpty()) {
                Text(S.task.plansNeverRun)
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    windows.forEachIndexed { index, window ->
                        ListRow(
                            icon = null,
                            title = formatPlanTime(window.claimedAtMs, is24Hour),
                            subtitle = windowLabel(window),
                            first = index == 0,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(S.design.okGotIt) } },
    )
}

/** What runs next stands on top, large. Below it everything that is on, then what is paused or done. */
@Composable
internal fun PlanList(
    on: List<TriggerDefinition>, off: List<TriggerDefinition>, windows: List<TriggerWindow>, nowMs: Long,
    name: (TriggerDefinition) -> String, miniApp: (TriggerDefinition) -> String?,
    onOpen: (TriggerDefinition) -> Unit, onToggle: (TriggerDefinition, Boolean) -> Unit, onNew: () -> Unit,
    use24Hour: Boolean = systemUses24Hour(),
) {
    if (on.isEmpty() && off.isEmpty()) {
        EmptyNote(S.task.plansEmpty, icon = EzerIcons.Clock)
        EzerButton(S.task.plansAdd, onNew, Modifier.fillMaxWidth().testTag("plans-first"), maxLines = 2)
        return
    }
    val next = on.filter { it.enabled && planProblem(it) == null && it.openPeople.isEmpty() }
        .mapNotNull { plan -> upcoming(plan, nowMs, 1).firstOrNull()?.let { plan to it } }.minByOrNull { it.second }
    next?.let { (plan, at) ->
        NextUp(name(plan), planRowText(plan, latestPlanWindow(windows, plan.id), miniApp(plan), use24Hour), at, nowMs, use24Hour,
            canToggle = canTogglePlan(plan, windows, nowMs), onClick = { onOpen(plan) }, onToggle = { onToggle(plan, it) })
    }
    listOf(S.task.plansOn to on.filter { it.id != next?.first?.id }, S.task.plansOff to off).filter { it.second.isNotEmpty() }.forEach { (label, plans) ->
        GroupLabel(label)
        GroupCard {
            plans.forEachIndexed { i, plan ->
                PlanRow(plan, name(plan), latestPlanWindow(windows, plan.id), first = i == 0, canToggle = canTogglePlan(plan, windows, nowMs),
                    miniApp = miniApp(plan), use24Hour = use24Hour, onClick = { onOpen(plan) }, onToggle = { onToggle(plan, it) })
            }
        }
    }
}

@Composable
private fun NextUp(title: String, text: PlanRowText, at: Long, nowMs: Long, use24Hour: Boolean, canToggle: Boolean, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    val c = EzerTheme.colors
    val locale = uiLocale()
    val time = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    val hour = c.hourColor(time.hour * 60 + time.minute)
    val touch = remember { MutableInteractionSource() }
    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).pressScale(interactionSource = touch).clip(EzerShapes.Card).background(c.hourGround(hour))
            .clickable(touch, LocalIndication.current, role = Role.Button, onClick = onClick).testTag("plans-next").padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val day = PlanTimeFormat.formatFriendlyDate(time.toLocalDate(), Instant.ofEpochMilli(nowMs).atZone(time.zone).toLocalDate(), S.task.plansToday, S.task.plansTomorrow, locale)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$day · ${S.task.plansQuickIn(time = formatDuration(at - nowMs, locale))}", Modifier.weight(1f), style = EzerType.Label, color = c.ink2)
            EzerSwitch(true, onToggle, Modifier.testTag("plans-next-switch").semantics { contentDescription = title }, enabled = canToggle)
        }
        BigTime(time.toLocalTime(), use24Hour, locale, c.ink, c.ink2)
        DayLine(time.toLocalTime(), hour, c.ink3.copy(alpha = 0.45f), hour)
        Text(title, style = EzerType.BodyStrong, color = c.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Text("${text.schedule}\n${text.detail}", style = EzerType.Caption, color = c.ink2)
    }
}

/** What a plan says about itself: when it runs and for whom, then how it went or what is missing. */
private class PlanRowText(val schedule: String, val detail: String, val detailColor: Color)

@Composable
private fun planRowText(plan: TriggerDefinition, last: TriggerWindow?, miniApp: String?, use24Hour: Boolean): PlanRowText {
    val status = when (planRowStatus(plan, last)) {
        PlanRowStatus.Running -> S.design.drawerRunning
        PlanRowStatus.RunningNow -> S.task.plansRunningNow
        PlanRowStatus.Done -> S.task.plansDone
        PlanRowStatus.Checked -> S.task.plansChecked
        PlanRowStatus.Failed -> S.platform.stepFailed
        PlanRowStatus.ResultPending -> S.task.plansResultPending
        PlanRowStatus.Paused -> S.taskEngine.chatPaused
    }
    val repeat = planRepeatText(plan, use24Hour)
    val subtitle = plan.conditionGoal?.let {
        (if (plan.notifyWhen == ConditionNotify.EachTimeMet) S.task.plansConditionEach(condition = it, schedule = repeat) else S.task.plansCondition(condition = it, schedule = repeat))
    } ?: repeat
    val to = (plan.people.map { it.name } + plan.openPeople).takeIf { it.isNotEmpty() }?.let { S.task.plansToNames(names = it.joinToString(S.data.listSep)) }
    val shownSubtitle = listOfNotNull(miniApp?.let { S.task.miniappPlanBelongs(app = it) }, to, subtitle).joinToString(" · ")
    val c = EzerTheme.colors
    val problem = planProblem(plan)
    val choose = plan.enabled && plan.openPeople.isNotEmpty()
    val detailColor = when {
        problem != null || choose -> c.warn
        last?.state == TriggerWindowState.Delivered -> c.ok
        last?.state == TriggerWindowState.Failed -> c.bad
        !plan.enabled && last?.state == TriggerWindowState.Unknown -> c.warn
        else -> c.ink3
    }
    val detail = when {
        problem != null -> problem
        choose -> S.task.plansToChoose
        last != null -> lastResult(plan, last, use24Hour)
        !plan.enabled -> status
        else -> S.task.plansNeverRun
    }
    return PlanRowText(shownSubtitle, detail, detailColor)
}

@Composable
private fun PlanRow(plan: TriggerDefinition, title: String, last: TriggerWindow?, first: Boolean, canToggle: Boolean,
    miniApp: String?, use24Hour: Boolean, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    val text = planRowText(plan, last, miniApp, use24Hour)
    ListRow(
        null, title, text.schedule, first = first, titleMaxLines = 3,
        detail = text.detail,
        detailColor = text.detailColor,
        onClick = onClick,
    ) { EzerSwitch(plan.enabled, onToggle, Modifier.semantics { contentDescription = title }, enabled = canToggle) }
}

/** What has to be corrected in the editor before the plan can run by the clock again. */
internal fun planProblem(plan: TriggerDefinition): String? = plan.clockProblem()?.let {
    if (it == PlanValidation.InvalidZone) S.task.plansErrorZone else S.task.plansErrorClock
}

internal enum class PlanSection { Running, Stopped, Completed }

internal enum class PlanRowStatus { Running, RunningNow, Done, Checked, Failed, ResultPending, Paused }

private val RUN_IN_FLIGHT = setOf(TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched)

internal fun planSection(plan: TriggerDefinition, windows: List<TriggerWindow>, nowMs: Long): PlanSection = when {
    plan.enabled || latestPlanWindow(windows, plan.id)?.state in RUN_IN_FLIGHT -> PlanSection.Running
    plan.intervalMs == null && plan.calendarTime == null && plan.nextAtMs <= nowMs -> PlanSection.Completed
    else -> PlanSection.Stopped
}

internal fun planRowStatus(plan: TriggerDefinition, last: TriggerWindow?): PlanRowStatus = when {
    plan.enabled -> PlanRowStatus.Running
    last != null && last.state in RUN_IN_FLIGHT -> PlanRowStatus.RunningNow
    last?.state == TriggerWindowState.Delivered -> PlanRowStatus.Done
    last?.state == TriggerWindowState.Skipped -> PlanRowStatus.Checked
    last?.state == TriggerWindowState.Failed -> PlanRowStatus.Failed
    last?.state == TriggerWindowState.Unknown -> PlanRowStatus.ResultPending
    else -> PlanRowStatus.Paused
}

private val LATEST_WINDOW_ORDER: Comparator<TriggerWindow> =
    compareBy<TriggerWindow> { it.claimedAtMs }.thenBy { it.dueAtMs }

internal fun latestPlanWindow(windows: List<TriggerWindow>, planId: String): TriggerWindow? {
    val mine = windows.filter { it.triggerId == planId }
    val latest = mine.maxWithOrNull(LATEST_WINDOW_ORDER) ?: return null
    return mine.filter { it.state in RUN_IN_FLIGHT && it.claimedAtMs >= latest.claimedAtMs }
        .maxWithOrNull(LATEST_WINDOW_ORDER) ?: latest
}

internal fun canTogglePlan(plan: TriggerDefinition, windows: List<TriggerWindow>, nowMs: Long): Boolean =
    if (!plan.enabled && plan.intervalMs == null && plan.calendarTime == null && plan.nextAtMs <= nowMs) false
    else plan.canToggle(windows)

fun formatPlanTime(ms: Long, use24Hour: Boolean): String {
    val zdt = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val date = PlanTimeFormat.formatFriendlyDate(zdt.toLocalDate(), java.time.LocalDate.now(zdt.zone), S.task.plansToday, S.task.plansTomorrow, uiLocale())
    return "$date ${ClockFormat.formatTime(zdt.toLocalTime(), use24Hour, uiLocale())}"
}

private fun miniAppNames(context: Context, plans: List<TriggerDefinition>): Map<String, String> {
    if (plans.none { it.miniappId != null }) return emptyMap()
    return (context.applicationContext as? com.shlok.ezer.contracts.MiniAppsAccess.Owner)
        ?.miniAppsAccess?.namesById().orEmpty()
}

private fun feedPlanTitles(context: Context, plans: List<TriggerDefinition>): Map<String, String> {
    val feedPlans = plans.filter { it.miniappId != null && it.miniappFeed != null }
    if (feedPlans.isEmpty()) return emptyMap()
    val access = (context.applicationContext as? com.shlok.ezer.contracts.MiniAppsAccess.Owner)
        ?.miniAppsAccess ?: return emptyMap()
    val manifests = feedPlans.mapNotNull { it.miniappId }.distinct().associateWith { id -> access.manifestOf(id) }
    return feedPlans.mapNotNull { plan ->
        com.shlok.ezer.core.engine.miniapp.Feeds.planTitle(plan, manifests[plan.miniappId])?.let { plan.id to it }
    }.toMap()
}

internal fun planRepeatText(plan: TriggerDefinition, use24Hour: Boolean): String {
    val zone = plan.calendarZone.takeIf { plan.calendarTime != null && it != ZoneId.systemDefault().id }?.let { " ($it)" }.orEmpty()
    return when {
        plan.calendarTime != null -> {
            val days = if (plan.calendarDays.isEmpty()) S.task.plansEveryDay else plan.calendarDays.joinToString(S.data.listSep) {
                if (it in 1..7) java.time.DayOfWeek.of(it).getDisplayName(java.time.format.TextStyle.SHORT, uiLocale()) else "?"
            }
            val times = plan.calendarClocks().joinToString(S.data.listSep) { clock ->
                runCatching { ClockFormat.formatTime(LocalTime.parse(clock), use24Hour, uiLocale()) }.getOrDefault(clock)
            }
            "$days $times$zone"
        }
        plan.intervalMs != null -> S.task.plansEveryMinutes(count = (plan.intervalMs!! / 60_000).toInt())
        else -> S.task.plansOnceAt(time = formatPlanTime(upcoming(plan, System.currentTimeMillis(), 1).firstOrNull() ?: plan.nextAtMs, use24Hour))
    }
}

private fun lastResult(plan: TriggerDefinition, w: TriggerWindow, use24Hour: Boolean): String {
    val value = plan.lastValue?.takeIf { w.state in setOf(TriggerWindowState.Skipped, TriggerWindowState.ActionDispatched, TriggerWindowState.Delivered) }
    return if (value != null) S.task.plansLastValue(time = formatPlanTime(w.dueAtMs, use24Hour), window = windowLabel(w), result = value)
    else S.task.plansLast(time = formatPlanTime(w.dueAtMs, use24Hour), window = windowLabel(w))
}

private fun windowLabel(w: TriggerWindow): String = when (w.state) {
    TriggerWindowState.Delivered -> S.task.plansDelivered
    TriggerWindowState.Skipped -> when (w.reason) {
        CONDITION_NOT_MET -> S.task.plansNotMet
        CONDITION_COOLDOWN -> S.task.plansCooldown
        CONDITION_PLAN_EDITED -> S.task.traceCancelled
        CONDITION_PLAN_DISABLED -> S.task.traceCancelled
        else -> S.task.plansUnchanged
    }
    TriggerWindowState.Failed -> failedReason(w)?.let { S.task.plansFailedReason(reason = it) } ?: S.platform.stepFailed
    TriggerWindowState.Unknown -> S.task.plansResultPending
    TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched -> S.task.plansRunningNow
}

internal fun failedReason(w: TriggerWindow): String? =
    w.reason?.takeIf { w.state == TriggerWindowState.Failed }?.trim()?.replace(Regex("\\s*\\n\\s*"), " ")?.ifBlank { null }

internal class PlanRunsInFlight(private val pendingMaxMs: Long = PENDING_POLL_MAX_MS) {
    private val pendingSince = mutableMapOf<String, Long>()

    fun check(snapshot: TriggerSnapshot, nowMs: Long): Boolean {
        val latest = snapshot.windows.groupBy { it.triggerId }.mapNotNull { (planId, ws) -> latestPlanWindow(ws, planId) }
        val pending = latest.filter { it.state == TriggerWindowState.Unknown }.map { it.key }.toSet()
        pendingSince.keys.retainAll(pending)
        return latest.any { w ->
            when (w.state) {
                in SETTLED -> false
                TriggerWindowState.Unknown -> nowMs - pendingSince.getOrPut(w.key) { nowMs } < pendingMaxMs
                else -> true
            }
        } || snapshot.triggers.any { it.enabled && it.clockProblem() == null && it.nextAtMs <= nowMs && it.executionAtOrAfter(nowMs) <= nowMs }
    }
}

private val SETTLED = setOf(TriggerWindowState.Delivered, TriggerWindowState.Skipped, TriggerWindowState.Failed)

private const val PENDING_POLL_MAX_MS = 3 * 60_000L

private const val PLAN_POLL_MS = 2_000L
