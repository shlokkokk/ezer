package com.shlok.ezer.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.cap.phone.setup.PhoneSetupCopy
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.ShizukuPlatformState
import com.shlok.ezer.core.device.shell.StepMark
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

class ShizukuActions(
    val onGet: () -> Unit = {},
    val onOpen: () -> Unit = {},
    val onWirelessDebugging: () -> Unit = {},
    val onAllow: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onGuide: () -> Unit = {},
)

internal enum class ShizukuStep { Install, Start, Allow, Connect }

/** The step to do now, or null once Ezer is connected through Shizuku. */
internal fun currentShizukuStep(shizuku: ShizukuPlatformState, helper: BuiltinShellStatus): ShizukuStep? = when {
    !shizuku.installed && !shizuku.running -> ShizukuStep.Install
    !shizuku.running -> ShizukuStep.Start
    !shizuku.permissionGranted -> ShizukuStep.Allow
    helper != BuiltinShellStatus.Running -> ShizukuStep.Connect
    else -> null
}

/** The way from no Shizuku to a connected helper. Each step ticks itself, and only the one to do now is explained. */
@Composable
internal fun ShizukuSteps(shizuku: ShizukuPlatformState, helper: BuiltinShellStatus, actions: ShizukuActions) {
    val c = EzerTheme.colors
    val now = currentShizukuStep(shizuku, helper)
    val failed = (helper as? BuiltinShellStatus.Failed)?.takeIf { now == ShizukuStep.Connect }
    Column(Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset - 3.dp, end = EzerTheme.rowInset, bottom = 16.dp).testTag("shizuku-steps")) {
        ShizukuStep.entries.forEach { step ->
            val mark = when {
                now == null || step < now -> StepMark.Done
                step > now -> StepMark.Todo
                failed != null -> StepMark.Failed
                else -> StepMark.Current
            }
            Step(step, mark) {
                when (step) {
                    ShizukuStep.Install -> {
                        Line(S.settings.phoneShizukuInstallBody)
                        Buttons { Action(S.settings.phoneShizukuGet, "shizuku-get", ButtonKind.Primary, actions.onGet) }
                    }
                    ShizukuStep.Start -> {
                        Line(S.settings.phoneShizukuStartWireless)
                        Line(S.settings.phoneShizukuStartPair)
                        Line(S.settings.phoneShizukuStartCode)
                        Line(S.settings.phoneShizukuStartStart)
                        Line(S.settings.phoneShizukuStartAgain)
                        Buttons {
                            Action(S.settings.phoneShizukuOpen, "shizuku-open", ButtonKind.Primary, actions.onOpen)
                            Action(S.settings.phoneShizukuSettings, "shizuku-wireless", ButtonKind.Tonal, actions.onWirelessDebugging)
                        }
                    }
                    ShizukuStep.Allow -> {
                        Line(S.settings.phoneShizukuAllowBody)
                        Buttons {
                            Action(S.settings.phoneShizukuAllow, "shizuku-allow", ButtonKind.Primary, actions.onAllow)
                            Action(S.settings.phoneShizukuOpen, "shizuku-open", ButtonKind.Tonal, actions.onOpen)
                        }
                    }
                    ShizukuStep.Connect -> if (failed == null) Line(S.settings.phoneShizukuConnecting) else {
                        val copy = PhoneSetupCopy.failure(failed.reason)
                        Line(copy.title)
                        Line(copy.body)
                        Buttons { Action(S.settings.phoneShizukuRetry, "shizuku-retry", ButtonKind.Primary, actions.onRetry) }
                    }
                }
            }
        }
        Text(S.settings.phoneShizukuRestartNote, Modifier.padding(start = TextStart, top = 12.dp), style = EzerType.Caption, color = c.ink3)
        if (now != null) {
            Buttons(Modifier.padding(start = TextStart)) { Action(S.settings.phoneShizukuGuide, "shizuku-guide", ButtonKind.Tonal, actions.onGuide) }
        }
    }
}

private val TextStart = 45.dp

@Composable
private fun Step(step: ShizukuStep, mark: StepMark, body: @Composable () -> Unit) {
    val c = EzerTheme.colors
    val active = mark == StepMark.Current || mark == StepMark.Failed
    val title = when (step) {
        ShizukuStep.Install -> S.settings.phoneShizukuStepInstall
        ShizukuStep.Start -> S.settings.phoneShizukuStepStart
        ShizukuStep.Allow -> S.settings.phoneShizukuStepAllow
        ShizukuStep.Connect -> if (mark == StepMark.Done) S.settings.phoneShizukuStepConnected else S.settings.phoneShizukuStepConnect
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp).testTag("shizuku-step-${step.name}"),
        verticalAlignment = if (active) Alignment.Top else Alignment.CenterVertically,
    ) {
        StepMarker(step.ordinal + 1, mark, expanded = false)
        Spacer(Modifier.width(15.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = if (active) EzerType.BodyStrong else EzerType.Body, color = if (mark == StepMark.Todo) c.ink3 else c.ink)
            if (active) body()
        }
    }
}

@Composable
private fun Line(text: String) {
    Text(text, Modifier.padding(top = 6.dp), style = EzerType.Caption, color = EzerTheme.colors.ink2)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier.padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun Action(text: String, tag: String, kind: ButtonKind, onClick: () -> Unit) {
    EzerButton(text, onClick, Modifier.testTag(tag), kind = kind, size = ButtonSize.Small)
}
