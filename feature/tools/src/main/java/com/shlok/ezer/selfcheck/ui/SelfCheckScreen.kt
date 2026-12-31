package com.shlok.ezer.selfcheck.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.cap.phone.setup.ShellGrantHints
import com.shlok.ezer.core.engine.selfcheck.SelfCheckEngineReport
import com.shlok.ezer.core.engine.selfcheck.SelfCheckEngineRunner
import com.shlok.ezer.core.engine.selfcheck.SelfCheckEngineState
import com.shlok.ezer.core.selfcheck.Advice
import com.shlok.ezer.core.selfcheck.CheckOutcome
import com.shlok.ezer.core.selfcheck.CheckResult
import com.shlok.ezer.core.selfcheck.CheckStatus
import com.shlok.ezer.core.selfcheck.SelfCheck
import com.shlok.ezer.diag.LogRedaction
import com.shlok.ezer.platform.EzerLinks
import com.shlok.ezer.selfcheck.AndroidSelfCheck
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.tools
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.FoldRow
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.openInBrowser
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object SelfCheckCopy {
    fun name(c: SelfCheck): String = (when (c) {
            SelfCheck.DEVICE -> S.tools.selfcheckCheckDevice
            SelfCheck.PERMISSIONS -> S.tools.selfcheckCheckPermissions
            SelfCheck.HELPER -> S.design.selfcheckCheckHelper
            SelfCheck.VIRTUAL_DISPLAY -> S.tools.selfcheckCheckDisplay
            SelfCheck.APP_LAUNCH -> S.tools.selfcheckCheckLaunch
            SelfCheck.SCREEN_READING -> S.tools.selfcheckCheckReading
            SelfCheck.ACTIONS -> S.tools.selfcheckCheckActions
            SelfCheck.STAYS_ALIVE -> S.tools.selfcheckCheckAlive
            SelfCheck.MAIN_SCREEN -> S.tools.selfcheckCheckMain
            SelfCheck.BROWSER -> S.tools.selfcheckCheckBrowser
            SelfCheck.SANDBOX -> S.tools.selfcheckCheckSandbox
            SelfCheck.APP_COPIES -> S.tools.selfcheckCheckCopies
        })

    fun status(s: CheckStatus): String = (when (s) {
            CheckStatus.Pending -> S.tools.selfcheckStatusPending
            CheckStatus.Running -> S.tools.selfcheckStatusRunning
            CheckStatus.Pass -> S.tools.selfcheckStatusPass
            CheckStatus.Partial -> S.tools.selfcheckStatusPartial
            CheckStatus.Fail -> S.tools.selfcheckStatusFail
            CheckStatus.Skipped -> S.tools.selfcheckStatusSkipped
        })

    
    fun line(r: CheckResult): String {
        r.blockedBy?.let { return S.tools.selfcheckLineNeeds(check = name(it)) }
        r.advice?.let { return advice(it) }
        return (when (r.status) {
                CheckStatus.Pending -> S.tools.selfcheckLinePending
                CheckStatus.Running -> S.tools.selfcheckLineRunning
                CheckStatus.Pass -> S.tools.selfcheckLinePass
                else -> S.tools.selfcheckLineOther
            })
    }

    fun advice(a: Advice): String = when (a) {
        Advice.KeyInjectDenied -> S.tools.selfcheckAdviceKeyDenied + " " + ShellGrantHints.hintFor()
        else -> adviceText(a)
    }

    private fun adviceText(a: Advice): String =
        when (a) {
            Advice.PhoneTooOld -> S.tools.selfcheckAdviceTooOld
            Advice.NoWirelessDebugging -> S.tools.selfcheckAdviceNoWireless
            Advice.PhoneControlUnavailable -> S.tools.selfcheckAdvicePhoneUnavailable
            Advice.TurnOnAccessibility -> S.tools.selfcheckAdviceA11yOff
            Advice.RestartAccessibility -> S.tools.selfcheckAdviceA11yRestart
            Advice.AllowNotifications -> S.tools.selfcheckAdviceNotifications
            Advice.AllowBattery -> S.tools.selfcheckAdviceBattery
            Advice.SetUpPhoneControl -> S.tools.selfcheckAdviceSetup
            Advice.DisplayFailed -> S.tools.selfcheckAdviceDisplay
            Advice.RootHelper -> S.tools.selfcheckAdviceRootHelper
            Advice.FocusShared -> S.tools.selfcheckAdviceFocus
            Advice.LaunchFailed -> S.tools.selfcheckAdviceLaunch
            Advice.OpenedOnMainScreen -> S.tools.selfcheckAdviceOnMain
            Advice.SettingsInUse -> S.tools.selfcheckAdviceSettingsInUse
            Advice.ReadFailed -> S.tools.selfcheckAdviceRead
            Advice.BlankFrames -> S.tools.selfcheckAdviceBlank
            Advice.ActionFailed -> S.tools.selfcheckAdviceAction
            Advice.KeyInjectDenied -> S.tools.selfcheckAdviceKeyDenied
            Advice.FramesStopped -> S.tools.selfcheckAdviceFrames
            Advice.MainScreenChanged -> S.tools.selfcheckAdviceMain
            Advice.NoWebView -> S.tools.selfcheckAdviceNoWebview
            Advice.WebFailed -> S.tools.selfcheckAdviceWeb
            Advice.SandboxUnsupported -> S.tools.selfcheckAdviceSandboxUnsupported
            Advice.SandboxNotPrepared -> S.tools.selfcheckAdviceSandboxNotPrepared
            Advice.SandboxFailed -> S.tools.selfcheckAdviceSandboxFailed
            Advice.TimedOut -> S.tools.selfcheckAdviceTimeout
            Advice.Error -> S.tools.selfcheckAdviceError
            Advice.OutOfTime -> S.tools.selfcheckAdviceOutOfTime
            Advice.Cancelled -> S.tools.selfcheckAdviceCancelled
        }
}

@Composable
fun SelfCheckScreen(status: SystemStatus, onBack: () -> Unit) {
    val context = LocalContext.current
    val taskState = remember(context) { com.shlok.ezer.task.TaskCenterState.of(context) }
    val current = rememberUpdatedState(status)
    val taskBusy by taskState.busy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var runner by remember { mutableStateOf<SelfCheckEngineRunner?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var screenOffJob by remember { mutableStateOf<Job?>(null) }
    var screenOffRunning by remember { mutableStateOf(false) }
    val screenOffResults = remember { MutableStateFlow(emptyList<Pair<String, CheckOutcome>>()) }
    val screenOffReport by screenOffResults.collectAsStateWithLifecycle()
    val idle = remember { MutableStateFlow(SelfCheckEngineState()) }
    val state by (runner?.state ?: idle).collectAsStateWithLifecycle()
    SelfCheckContent(
        state = state,
        taskBusy = taskBusy,
        onStart = {
            val r = SelfCheckEngineRunner(AndroidSelfCheck(context) { current.value })
            runner = r
            job = scope.launch(Dispatchers.Default) { r.run() }
        },
        onCancel = { job?.cancel() },
        onCopy = { copyReport(context, render(state), S.tools.selfcheckCopied) },
        onGithub = {
            copyReport(context, render(state), S.tools.selfcheckGithubCopied)
            openInBrowser(context, SelfCheckEngineReport.issueUrl(EzerLinks.NEW_ISSUE, state.facts))
        },
        onBack = onBack,
        canStart = !screenOffRunning,
        screenOffContent = {
            if (state.phase != SelfCheckEngineState.Phase.Running) ScreenOffCheck(
                screenOffRunning, screenOffReport, enabled = screenOffRunning || !taskBusy,
                onClick = {
                    if (screenOffRunning) {
                        screenOffJob?.cancel()
                    } else if (job?.isActive != true) {
                        screenOffResults.value = emptyList()
                        screenOffRunning = true
                        screenOffJob = scope.launch {
                            try {
                                withContext(Dispatchers.Default) {
                                    AndroidSelfCheck(context) { current.value }.checkScreenOff({ taskState.busy.value }) { stage, result ->
                                        screenOffResults.update { it + (stage to result) }
                                    }
                                }
                            } finally {
                                screenOffRunning = false
                            }
                        }
                    }
                },
                onCopy = {
                    val report = screenOffReport.joinToString("\n") { (stage, result) -> "$stage · ${SelfCheckCopy.status(result.status)}: ${result.detail}" }
                    copyReport(context, report, S.tools.selfcheckCopied)
                },
            )
        },
    )
}

private fun render(s: SelfCheckEngineState) = SelfCheckEngineReport.render(s, LogRedaction::sanitize)

private fun copyReport(context: Context, text: String, toast: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(SelfCheckEngineReport.HEADER, text))
    context.showNotice(toast, long = true)
}

@Composable
fun SelfCheckContent(
    state: SelfCheckEngineState,
    taskBusy: Boolean,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onCopy: () -> Unit,
    onGithub: () -> Unit,
    onBack: () -> Unit,
    canStart: Boolean = true,
    screenOffContent: (@Composable () -> Unit)? = null,
) {
    val running = state.phase == SelfCheckEngineState.Phase.Running
    val rows = state.results.filter { !state.ended || it.status != CheckStatus.Pass }
    val passed = state.results.filter { state.ended && it.status == CheckStatus.Pass }
    val wrong = state.results.count { it.status == CheckStatus.Fail || it.status == CheckStatus.Partial }
    var passedOpen by rememberSaveable { mutableStateOf(false) }
    var reportOpen by rememberSaveable(state.ended) { mutableStateOf(state.ended && wrong > 0) }
    PageScaffold(S.design.selfcheckTitle, onBack) {
        CheckBoard(state, wrong)
        if (running) {
            EzerButton(S.tools.selfcheckCancel, onCancel, Modifier.fillMaxWidth().testTag("selfcheck-cancel"), kind = ButtonKind.Tonal)
        } else {
            EzerButton(
                if (state.ended) S.tools.selfcheckAgain else S.tools.selfcheckStart, onStart,
                Modifier.fillMaxWidth().testTag("selfcheck-start"), enabled = !taskBusy && canStart,
            )
            if (taskBusy) FooterNote(S.tools.selfcheckTaskRunning, Modifier.padding(top = 8.dp), color = EzerTheme.colors.warn)
        }

        if (rows.isNotEmpty()) {
            GroupLabel(if (state.ended) S.tools.selfcheckLook else S.tools.selfcheckChecks, Modifier.padding(top = 12.dp))
            GroupCard { rows.forEachIndexed { i, r -> CheckRow(r, first = i == 0) } }
        }
        if (passed.isNotEmpty()) GroupCard(Modifier.padding(top = 12.dp)) {
            FoldRow(S.tools.selfcheckPassed(count = passed.size), passedOpen, { passedOpen = !passedOpen }, Modifier.testTag("selfcheck-passed"), EzerIcons.Check, TileTone.Ok) {
                Column { passed.forEachIndexed { i, r -> CheckRow(r, first = i == 0) } }
            }
        }
        screenOffContent?.invoke()

        if (state.ended) {
            val text = remember(state) { render(state) }
            Spacer(Modifier.height(EzerTheme.dims.sectionGap))
            GroupCard {
                FoldRow(S.tools.selfcheckReport, reportOpen, { reportOpen = !reportOpen }, Modifier.testTag("selfcheck-report-row"), EzerIcons.Doc, subtitle = S.tools.selfcheckReportNote) {
                    val c = EzerTheme.colors
                    Column(Modifier.padding(horizontal = EzerTheme.rowInset)) {
                        Box(
                            Modifier.fillMaxWidth().testTag("selfcheck-report").background(c.fill, EzerShapes.Chip)
                                .horizontalScroll(rememberScrollState()).padding(12.dp),
                        ) { Text(text, fontFamily = FontFamily.Monospace, style = EzerType.Hint, color = c.ink2) }
                        val large = LocalDensity.current.fontScale >= 1.3f
                        FlowRow(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            val wide = if (large) Modifier.fillMaxWidth() else Modifier.weight(1f)
                            EzerButton(S.tools.selfcheckCopy, onCopy, wide.testTag("selfcheck-copy"), maxLines = 2)
                            EzerButton(S.tools.selfcheckGithub, onGithub, wide.testTag("selfcheck-github"), kind = ButtonKind.Tonal, maxLines = 2)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CheckRow(r: CheckResult, first: Boolean) {
    val (icon, tone) = look(r.status)
    // What passed says so with its tick alone.
    val line = if (r.status == CheckStatus.Pass || r.status == CheckStatus.Pending) null else SelfCheckCopy.line(r)
    ListRow(icon, SelfCheckCopy.name(r.check), line, first = first, tone = tone) { RowValue(SelfCheckCopy.status(r.status), valueTone(r.status)) }
}

/** The check that needs the screen off: what it is for, what to do for it, then what it found. */
@Composable
internal fun ScreenOffCheck(running: Boolean, results: List<Pair<String, CheckOutcome>>, enabled: Boolean, onClick: () -> Unit, onCopy: () -> Unit) {
    val c = EzerTheme.colors
    Spacer(Modifier.height(EzerTheme.dims.sectionGap))
    Column(Modifier.fillMaxWidth().background(c.fill, EzerShapes.Card).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(S.tools.selfcheckScreenOffTitle, style = EzerType.BodyStrong, color = c.ink)
        Text(if (running) S.tools.selfcheckScreenOffWait else S.tools.selfcheckScreenOffSub, style = EzerType.Caption, color = c.ink2)
        for ((stage, result) in results) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val (icon, tone) = look(result.status)
            Icon(icon, SelfCheckCopy.status(result.status), Modifier.padding(top = 2.dp).size(18.dp), tint = if (tone == TileTone.Bad) c.bad else if (tone == TileTone.Warn) c.warn else c.ok)
            Column {
                Text(stage, style = EzerType.Body, color = c.ink)
                Text(result.detail, style = EzerType.Caption, color = c.ink2)
            }
        }
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EzerButton(
                if (running) S.tools.selfcheckCancel else S.tools.selfcheckScreenOffStart, onClick,
                Modifier.testTag("selfcheck-screen-off-start"), kind = ButtonKind.Secondary, size = ButtonSize.Small, enabled = enabled, maxLines = 2,
            )
            if (!running && results.isNotEmpty()) EzerButton(S.tools.selfcheckCopy, onCopy, kind = ButtonKind.Secondary, size = ButtonSize.Small, maxLines = 2)
        }
    }
}

private fun look(s: CheckStatus): Pair<ImageVector, TileTone> = when (s) {
    CheckStatus.Pending -> EzerIcons.Clock to TileTone.Neutral
    CheckStatus.Running -> EzerIcons.Refresh to TileTone.Accent
    CheckStatus.Pass -> EzerIcons.Check to TileTone.Ok
    CheckStatus.Partial -> EzerIcons.Exclaim to TileTone.Warn
    CheckStatus.Fail -> EzerIcons.Close to TileTone.Bad
    CheckStatus.Skipped -> EzerIcons.More to TileTone.Neutral
}

private fun valueTone(s: CheckStatus): ValueTone = when (s) {
    CheckStatus.Pass -> ValueTone.Ok
    CheckStatus.Partial -> ValueTone.Warn
    CheckStatus.Fail -> ValueTone.Bad
    else -> ValueTone.Plain
}
