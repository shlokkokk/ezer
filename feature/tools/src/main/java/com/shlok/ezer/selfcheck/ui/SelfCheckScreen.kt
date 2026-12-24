package com.shlok.ezer.selfcheck.ui

import com.shlok.ezer.design.R as DesignR
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.feature.tools.R
import com.shlok.ezer.platform.EzerLinks
import com.shlok.ezer.core.selfcheck.Advice
import com.shlok.ezer.core.selfcheck.CheckOutcome
import com.shlok.ezer.core.selfcheck.CheckResult
import com.shlok.ezer.core.selfcheck.CheckStatus
import com.shlok.ezer.core.selfcheck.SelfCheck
import com.shlok.ezer.core.selfcheck.SelfCheckReport
import com.shlok.ezer.core.selfcheck.SelfCheckRunner
import com.shlok.ezer.core.selfcheck.SelfCheckState
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.selfcheck.AndroidSelfCheck
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.ui.openInBrowser
import com.shlok.ezer.cap.phone.setup.ShellGrantHints
import com.shlok.ezer.diag.LogRedaction

object SelfCheckCopy {
    fun name(c: SelfCheck): String = tr(
        when (c) {
            SelfCheck.DEVICE -> R.string.selfcheck_check_device
            SelfCheck.PERMISSIONS -> R.string.selfcheck_check_permissions
            SelfCheck.HELPER -> DesignR.string.selfcheck_check_helper
            SelfCheck.VIRTUAL_DISPLAY -> R.string.selfcheck_check_display
            SelfCheck.APP_LAUNCH -> R.string.selfcheck_check_launch
            SelfCheck.SCREEN_READING -> R.string.selfcheck_check_reading
            SelfCheck.ACTIONS -> R.string.selfcheck_check_actions
            SelfCheck.STAYS_ALIVE -> R.string.selfcheck_check_alive
            SelfCheck.MAIN_SCREEN -> R.string.selfcheck_check_main
            SelfCheck.BROWSER -> R.string.selfcheck_check_browser
            SelfCheck.SANDBOX -> R.string.selfcheck_check_sandbox
            SelfCheck.APP_COPIES -> R.string.selfcheck_check_copies
        },
    )

    fun status(s: CheckStatus): String = tr(
        when (s) {
            CheckStatus.Pending -> R.string.selfcheck_status_pending
            CheckStatus.Running -> R.string.selfcheck_status_running
            CheckStatus.Pass -> R.string.selfcheck_status_pass
            CheckStatus.Partial -> R.string.selfcheck_status_partial
            CheckStatus.Fail -> R.string.selfcheck_status_fail
            CheckStatus.Skipped -> R.string.selfcheck_status_skipped
        },
    )

    
    fun line(r: CheckResult): String {
        r.blockedBy?.let { return tr(R.string.selfcheck_line_needs, name(it)) }
        r.advice?.let { return advice(it) }
        return tr(
            when (r.status) {
                CheckStatus.Pending -> R.string.selfcheck_line_pending
                CheckStatus.Running -> R.string.selfcheck_line_running
                CheckStatus.Pass -> R.string.selfcheck_line_pass
                else -> R.string.selfcheck_line_other
            },
        )
    }

    fun advice(a: Advice): String = when (a) {
        Advice.KeyInjectDenied -> tr(R.string.selfcheck_advice_key_denied) + " " + tr(ShellGrantHints.hintFor())
        else -> tr(adviceText(a))
    }

    private fun adviceText(a: Advice): Int =
        when (a) {
            Advice.PhoneTooOld -> R.string.selfcheck_advice_too_old
            Advice.NoWirelessDebugging -> R.string.selfcheck_advice_no_wireless
            Advice.PhoneControlUnavailable -> R.string.selfcheck_advice_phone_unavailable
            Advice.TurnOnAccessibility -> R.string.selfcheck_advice_a11y_off
            Advice.RestartAccessibility -> R.string.selfcheck_advice_a11y_restart
            Advice.AllowNotifications -> R.string.selfcheck_advice_notifications
            Advice.AllowBattery -> R.string.selfcheck_advice_battery
            Advice.SetUpPhoneControl -> R.string.selfcheck_advice_setup
            Advice.DisplayFailed -> R.string.selfcheck_advice_display
            Advice.RootHelper -> R.string.selfcheck_advice_root_helper
            Advice.FocusShared -> R.string.selfcheck_advice_focus
            Advice.LaunchFailed -> R.string.selfcheck_advice_launch
            Advice.OpenedOnMainScreen -> R.string.selfcheck_advice_on_main
            Advice.SettingsInUse -> R.string.selfcheck_advice_settings_in_use
            Advice.ReadFailed -> R.string.selfcheck_advice_read
            Advice.BlankFrames -> R.string.selfcheck_advice_blank
            Advice.ActionFailed -> R.string.selfcheck_advice_action
            Advice.KeyInjectDenied -> R.string.selfcheck_advice_key_denied
            Advice.FramesStopped -> R.string.selfcheck_advice_frames
            Advice.MainScreenChanged -> R.string.selfcheck_advice_main
            Advice.NoWebView -> R.string.selfcheck_advice_no_webview
            Advice.WebFailed -> R.string.selfcheck_advice_web
            Advice.SandboxUnsupported -> R.string.selfcheck_advice_sandbox_unsupported
            Advice.SandboxNotPrepared -> R.string.selfcheck_advice_sandbox_not_prepared
            Advice.SandboxFailed -> R.string.selfcheck_advice_sandbox_failed
            Advice.TimedOut -> R.string.selfcheck_advice_timeout
            Advice.Error -> R.string.selfcheck_advice_error
            Advice.OutOfTime -> R.string.selfcheck_advice_out_of_time
            Advice.Cancelled -> R.string.selfcheck_advice_cancelled
        }
}

@Composable
fun SelfCheckScreen(status: SystemStatus, onBack: () -> Unit) {
    val context = LocalContext.current
    val taskState = remember(context) { com.shlok.ezer.task.TaskCenterState.of(context) }
    val current = rememberUpdatedState(status)
    val taskBusy by taskState.busy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var runner by remember { mutableStateOf<SelfCheckRunner?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var screenOffJob by remember { mutableStateOf<Job?>(null) }
    var screenOffRunning by remember { mutableStateOf(false) }
    val screenOffResults = remember { MutableStateFlow(emptyList<Pair<Int, CheckOutcome>>()) }
    val screenOffReport by screenOffResults.collectAsStateWithLifecycle()
    val idle = remember { MutableStateFlow(SelfCheckState()) }
    val state by (runner?.state ?: idle).collectAsStateWithLifecycle()
    SelfCheckContent(
        state = state,
        taskBusy = taskBusy,
        onStart = {
            val r = SelfCheckRunner(AndroidSelfCheck(context) { current.value })
            runner = r
            job = scope.launch(Dispatchers.Default) { r.run() }
        },
        onCancel = { job?.cancel() },
        onCopy = { copyReport(context, render(state), tr(R.string.selfcheck_copied)) },
        onGithub = {
            copyReport(context, render(state), tr(R.string.selfcheck_github_copied))
            openInBrowser(context, SelfCheckReport.issueUrl(EzerLinks.NEW_ISSUE, state.facts))
        },
        onBack = onBack,
        canStart = !screenOffRunning,
        screenOffContent = {
            if (state.phase != SelfCheckState.Phase.Running) {
                EzerButton(
                    stringResource(if (screenOffRunning) R.string.selfcheck_cancel else R.string.selfcheck_screen_off_start),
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
                    modifier = Modifier.fillMaxWidth().testTag("selfcheck-screen-off-start"),
                    enabled = screenOffRunning || !taskBusy,
                    kind = ButtonKind.Tonal,
                )
                if (screenOffRunning && screenOffReport.isEmpty()) FooterNote(stringResource(R.string.selfcheck_screen_off_wait))
                if (screenOffReport.isNotEmpty()) {
                    val report = screenOffReport.joinToString("\n") { (stage, result) ->
                        "${tr(stage)} · ${SelfCheckCopy.status(result.status)} — ${result.detail}"
                    }
                    FooterNote(report)
                    if (!screenOffRunning) EzerButton(
                        stringResource(R.string.selfcheck_copy),
                        onClick = { copyReport(context, report, tr(R.string.selfcheck_copied)) },
                        kind = ButtonKind.Tonal,
                    )
                }
            }
        },
    )
}

private fun render(s: SelfCheckState) = SelfCheckReport.render(s, LogRedaction::sanitize)

private fun copyReport(context: Context, text: String, toast: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(SelfCheckReport.HEADER, text))
    context.showNotice(toast, long = true)
}

@Composable
fun SelfCheckContent(
    state: SelfCheckState,
    taskBusy: Boolean,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onCopy: () -> Unit,
    onGithub: () -> Unit,
    onBack: () -> Unit,
    canStart: Boolean = true,
    screenOffContent: (@Composable () -> Unit)? = null,
) {
    val running = state.phase == SelfCheckState.Phase.Running
    PageScaffold(stringResource(DesignR.string.selfcheck_title), onBack) {
        PageIntro(stringResource(R.string.selfcheck_intro))
        if (running) {
            EzerButton(stringResource(R.string.selfcheck_cancel), onCancel, Modifier.fillMaxWidth().testTag("selfcheck-cancel"), kind = ButtonKind.Tonal)
        } else {
            EzerButton(
                stringResource(if (state.ended) R.string.selfcheck_again else R.string.selfcheck_start), onStart,
                Modifier.fillMaxWidth().testTag("selfcheck-start"), enabled = !taskBusy && canStart,
            )
            if (taskBusy) FooterNote(stringResource(R.string.selfcheck_task_running), Modifier.padding(top = 8.dp), color = EzerTheme.colors.warn)
        }

        screenOffContent?.invoke()
        GroupLabel(stringResource(R.string.selfcheck_checks), Modifier.padding(top = 12.dp))
        GroupCard {
            state.results.forEachIndexed { i, r ->
                val (icon, tone) = look(r.status)
                ListRow(
                    icon, SelfCheckCopy.name(r.check), SelfCheckCopy.line(r), first = i == 0, tone = tone,
                ) { RowValue(SelfCheckCopy.status(r.status), valueTone(r.status)) }
            }
        }

        if (state.ended) {
            val text = remember(state) { render(state) }
            GroupLabel(stringResource(R.string.selfcheck_report))
            val c = EzerTheme.colors
            Box(
                Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 360.dp).testTag("selfcheck-report")
                    .background(c.fill, EzerShapes.Chip).verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState()).padding(12.dp),
            ) {
                Text(text, fontFamily = FontFamily.Monospace, style = EzerType.Hint, color = c.ink2)
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EzerButton(stringResource(R.string.selfcheck_copy), onCopy, Modifier.weight(1f).testTag("selfcheck-copy"))
                EzerButton(stringResource(R.string.selfcheck_github), onGithub, Modifier.weight(1f).testTag("selfcheck-github"), kind = ButtonKind.Tonal)
            }
            FooterNote(stringResource(R.string.selfcheck_report_note))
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
