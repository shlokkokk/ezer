package com.shlok.ezer.settings.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.shlok.ezer.cap.phone.setup.PhoneSetupCopy
import com.shlok.ezer.cap.phone.setup.ShizukuStart
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.ShizukuPlatformState
import com.shlok.ezer.core.device.shell.StepMark
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

class ShizukuActions(
    /** Starts Shizuku through the connection Ezer has. */
    val onStart: () -> Unit = {},
    /** Connects phone control first, and then starts Shizuku. */
    val onSetUp: () -> Unit = {},
    val start: ShizukuStart = ShizukuStart.Idle,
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
    var byHand by rememberSaveable { mutableStateOf(false) }
    val failed = (helper as? BuiltinShellStatus.Failed)?.takeIf { now == ShizukuStep.Connect }
    ConnectionSteps("shizuku-steps") {
        ShizukuStep.entries.forEach { step ->
            val mark = when {
                now == null || step < now -> StepMark.Done
                step > now -> StepMark.Todo
                failed != null -> StepMark.Failed
                else -> StepMark.Current
            }
            ConnectionStep(step.ordinal + 1, shizukuStepTitle(step, mark), mark, "shizuku-step-${step.name}") {
                when (step) {
                    ShizukuStep.Install -> {
                        StepLine(S.settings.phoneShizukuInstallBody)
                        StepButtons { StepButton(S.settings.phoneShizukuGet, "shizuku-get", ButtonKind.Primary, actions.onGet) }
                    }
                    ShizukuStep.Start -> {
                        val connected = helper == BuiltinShellStatus.Running
                        val working = actions.start == ShizukuStart.Working || (actions.start == ShizukuStart.Waiting && helper == BuiltinShellStatus.Connecting)
                        StepLine(
                            when {
                                working -> S.settings.phoneShizukuStarting
                                actions.start == ShizukuStart.Failed -> S.settings.phoneShizukuStartFailed
                                connected -> S.settings.phoneShizukuStartForMe
                                else -> S.settings.phoneShizukuSetUpForMe
                            },
                        )
                        if (!working) StepButtons {
                            if (connected) StepButton(S.settings.phoneShizukuStartAction, "shizuku-start-auto", ButtonKind.Primary, actions.onStart)
                            else StepButton(S.settings.phoneShizukuSetUpAction, "shizuku-setup-auto", ButtonKind.Primary, actions.onSetUp)
                            StepButton(S.settings.phoneShizukuByHand, "shizuku-by-hand", ButtonKind.Tonal) { byHand = !byHand }
                        }
                        if (byHand && !working) {
                            StepLine(S.settings.phoneShizukuStartWireless)
                            StepLine(S.settings.phoneShizukuStartPair)
                            StepLine(S.settings.phoneShizukuStartCode)
                            StepLine(S.settings.phoneShizukuStartStart)
                            StepLine(S.settings.phoneShizukuStartAgain)
                            StepButtons {
                                StepButton(S.settings.phoneShizukuOpen, "shizuku-open", ButtonKind.Tonal, actions.onOpen)
                                StepButton(S.settings.phoneShizukuSettings, "shizuku-wireless", ButtonKind.Tonal, actions.onWirelessDebugging)
                            }
                        }
                    }
                    ShizukuStep.Allow -> {
                        StepLine(S.settings.phoneShizukuAllowBody)
                        StepButtons {
                            StepButton(S.settings.phoneShizukuAllow, "shizuku-allow", ButtonKind.Primary, actions.onAllow)
                            StepButton(S.settings.phoneShizukuOpen, "shizuku-open", ButtonKind.Tonal, actions.onOpen)
                        }
                    }
                    ShizukuStep.Connect -> if (failed == null) StepLine(S.settings.phoneShizukuConnecting) else {
                        val copy = PhoneSetupCopy.failure(failed.reason)
                        StepLine(copy.title)
                        StepLine(copy.body)
                        StepButtons { StepButton(S.settings.phoneShizukuRetry, "shizuku-retry", ButtonKind.Primary, actions.onRetry) }
                    }
                }
            }
        }
        Text(S.settings.phoneShizukuRestartNote, Modifier.padding(start = StepTextStart, top = 12.dp), style = EzerType.Caption, color = c.ink3)
        if (now != null) {
            StepButtons(Modifier.padding(start = StepTextStart)) { StepButton(S.settings.phoneShizukuGuide, "shizuku-guide", ButtonKind.Tonal, actions.onGuide) }
        }
    }
}

@Composable
private fun shizukuStepTitle(step: ShizukuStep, mark: StepMark): String = when (step) {
    ShizukuStep.Install -> S.settings.phoneShizukuStepInstall
    ShizukuStep.Start -> S.settings.phoneShizukuStepStart
    ShizukuStep.Allow -> S.settings.phoneShizukuStepAllow
    ShizukuStep.Connect -> if (mark == StepMark.Done) S.settings.phoneShizukuStepConnected else S.settings.phoneShizukuStepConnect
}
