package com.shlok.ezer.task.ui

import com.shlok.ezer.ui.components.named
import com.shlok.ezer.i18n.ClockFormat
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.shlok.ezer.contracts.ConversationOps
import com.shlok.ezer.ui.components.EzerDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.shlok.ezer.core.trigger.PlanValidation
import com.shlok.ezer.core.trigger.clockProblem
import com.shlok.ezer.core.trigger.CONDITION_COOLDOWN
import com.shlok.ezer.core.trigger.CONDITION_NOT_MET
import com.shlok.ezer.core.trigger.CONDITION_PLAN_DISABLED
import com.shlok.ezer.core.trigger.CONDITION_PLAN_EDITED
import com.shlok.ezer.core.trigger.ConditionNotify
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState
import com.shlok.ezer.core.engine.trigger.canToggle
import com.shlok.ezer.core.engine.trigger.toCopyPlanDraft
import com.shlok.ezer.core.engine.trigger.upcoming
import com.shlok.ezer.task.TriggerRuntime
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.BarIconButton
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.ui.components.SubPage
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import java.time.Instant
import com.shlok.ezer.i18n.uiLocale
import java.time.ZoneId
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.strings.task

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
        if (snapshot.triggers.isEmpty()) {
            EmptyNote(S.task.plansEmpty, icon = EzerIcons.Clock)
        }
        listOf(on, off).filter { it.isNotEmpty() }.forEachIndexed { k, plans ->
            if (k > 0) Spacer(Modifier.height(12.dp))
            GroupCard {
                plans.forEachIndexed { i, plan ->
                    val last = latestPlanWindow(snapshot.windows, plan.id)
                    val canToggleHere = canTogglePlan(plan, snapshot.windows, nowMs)
                    PlanRow(plan, feedTitles[plan.id] ?: plan.reminderText ?: plan.goal, last, first = i == 0, canToggle = canToggleHere,
                        miniApp = plan.miniappId?.let { miniAppNames[it] ?: it },
                        onClick = { acting = plan }, onToggle = { on -> act { TriggerRuntime.setEnabled(context, plan.id, on) } })
                }
            }
        }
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

@Composable
private fun PlanRow(plan: TriggerDefinition, title: String, last: TriggerWindow?, first: Boolean, canToggle: Boolean,
    miniApp: String?, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    val status = when (planRowStatus(plan, last)) {
        PlanRowStatus.Running -> S.design.drawerRunning
        PlanRowStatus.RunningNow -> S.task.plansRunningNow
        PlanRowStatus.Done -> S.task.plansDone
        PlanRowStatus.Checked -> S.task.plansChecked
        PlanRowStatus.Failed -> S.platform.stepFailed
        PlanRowStatus.ResultPending -> S.task.plansResultPending
        PlanRowStatus.Paused -> S.taskEngine.chatPaused
    }
    val is24Hour = systemUses24Hour()
    val repeat = planRepeatText(plan, is24Hour)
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
        last != null -> lastResult(plan, last, is24Hour)
        !plan.enabled -> status
        else -> S.task.plansNeverRun
    }
    ListRow(
        null, title, shownSubtitle, first = first, titleMaxLines = 2,
        detail = detail,
        detailColor = detailColor,
        onClick = onClick,
    ) { EzerSwitch(plan.enabled, onToggle, enabled = canToggle) }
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
        com.shlok.ezer.core.miniapp.Feeds.planTitle(plan, manifests[plan.miniappId])?.let { plan.id to it }
    }.toMap()
}

internal fun planRepeatText(plan: TriggerDefinition, use24Hour: Boolean): String {
    val zone = plan.calendarZone.takeIf { plan.calendarTime != null && it != ZoneId.systemDefault().id }?.let { " ($it)" }.orEmpty()
    return when {
        plan.calendarTime != null -> {
            val days = if (plan.calendarDays.isEmpty()) S.task.plansEveryDay else plan.calendarDays.joinToString(S.data.listSep) {
                if (it in 1..7) java.time.DayOfWeek.of(it).getDisplayName(java.time.format.TextStyle.SHORT, uiLocale()) else "?"
            }
            "$days ${plan.calendarClocks().joinToString(S.data.listSep)}$zone"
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
