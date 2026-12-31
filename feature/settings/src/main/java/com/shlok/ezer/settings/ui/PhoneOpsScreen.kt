package com.shlok.ezer.settings.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.shlok.ezer.cap.phone.setup.PhoneSetupCopy
import com.shlok.ezer.contracts.SettingsFocusKey
import com.shlok.ezer.core.engine.phone.OperatingPace
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.HelperRestart
import com.shlok.ezer.core.run.PhonePause
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.settings.Problem
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerCard
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.FoldRow
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.LocalFocusTarget
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.StateCard
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.delay

private const val SHIZUKU_LOOK_MS = 1_500L

@Composable
fun PhoneOpsScreen(
    status: SystemStatus,
    androidRelease: String,
    onProblem: (Problem) -> Unit,
    onBack: () -> Unit,
    onRefreshShizuku: () -> Unit = {},
    
    wirelessActions: WirelessActions = WirelessActions(),
    rootPresent: Boolean = false,
    
    usbCommand: String = "",
    onCopyUsbCommand: () -> Unit = {},
    shizukuActions: ShizukuActions = ShizukuActions(),
    onOpenRoot: () -> Unit = {},
    
    splashSkip: Boolean = true,
    onSplashSkip: ((Boolean) -> Unit)? = null,
    phonePause: PhonePause? = null,
    onPhonePause: ((PhonePause?) -> Unit)? = null,
    
    folders: List<String>? = null,
    onOpenFolders: () -> Unit = {},
    
    permissions: Pair<String, ValueTone>? = null,
    onOpenPermissions: () -> Unit = {},
    onOpenSelfCheck: () -> Unit = {},
    
    operatingPace: OperatingPace? = null,
    onOpenPace: () -> Unit = {},
    
    pocketAvailable: Boolean = false,
    
    screenOff: (@Composable () -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
) {
    // Android says when a switch changes, but not when Shizuku is installed or allows Ezer from its own list. In split screen
    // this page stays in front all the while, so it asks again while it can be seen.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val refreshShizuku by rememberUpdatedState(onRefreshShizuku)
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { refreshShizuku(); delay(SHIZUKU_LOOK_MS) }
        }
    }
    val check = Prerequisites.check(status, hasMainModel = true)
    PageScaffold(S.device.settingsPhoneOps, onBack, scrollState = scrollState) {
        val modern = status.sdkInt >= Prerequisites.MIN_SDK
        val blocked = check.problems.any { it is Problem.SystemTooOld || it is Problem.PhoneHelper || it is Problem.Accessibility }
        // The card for a pause also says that all is well, so the status only stands beside it when there is something to say.
        val canPause = modern && onPhonePause != null && (phonePause != null || !blocked)
        if (!canPause || (phonePause == null && Problem.FocusMayLeak in check.problems)) PhoneOpsStatusCard(status, check.problems, onProblem)
        if (canPause) PhonePauseCard(phonePause, if (blocked) null else helperChannel(status), onPhonePause)
        if (modern) {
            ConnectionRows(status, rootPresent, usbCommand, onCopyUsbCommand, wirelessActions, shizukuActions, onOpenRoot)
        }
        // Permissions live under safety. They are named here only while a missing one is in the way.
        permissions?.takeIf { it.second == ValueTone.Warn }?.let { (value, tone) ->
            GroupCard(Modifier.padding(top = 12.dp)) {
                ListRow(EzerIcons.Shield, S.settings.permissions, first = true, onClick = onOpenPermissions, modifier = Modifier.testTag("settings-permissions")) {
                    RowValue(value, tone); RowChevron()
                }
            }
        }
        WorkRows(
            folders, onOpenFolders,
            operatingPace.takeIf { modern }, onOpenPace, modern && pocketAvailable,
        )
        screenOff?.invoke()
        val splash = if (modern) onSplashSkip else null
        if (splash != null || modern) GroupCard(Modifier.padding(top = 12.dp)) {
            var first = true
            fun takeFirst(): Boolean = first.also { first = false }
            splash?.let { change ->
                val label = S.settings.splashSkip
                ListRow(
                    EzerIcons.TouchControl, label, S.settings.splashSkipSub, first = takeFirst(),
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.SPLASH_SKIP),
                ) {
                    EzerSwitch(splashSkip, change, Modifier.semantics { contentDescription = label })
                }
            }
            if (modern) {
                ListRow(
                    EzerIcons.ListChecks, S.design.selfcheckTitle, first = takeFirst(),
                    onClick = onOpenSelfCheck, modifier = Modifier.testTag("phone-self-check"),
                ) { RowChevron() }
            }
        }
    }
}

@Composable
private fun WorkRows(
    folders: List<String>?, onOpenFolders: () -> Unit,
    operatingPace: OperatingPace?, onOpenPace: () -> Unit,
    pocketAvailable: Boolean,
) {
    if (folders == null && operatingPace == null) return
    GroupLabel(S.settings.phoneOpsGroupWork)
    GroupCard(note = if (pocketAvailable) S.settings.pocketModeSummary else null) {
        var first = true
        fun takeFirst(): Boolean = first.also { first = false }
        folders?.size?.let { count ->
            ListRow(
                EzerIcons.Folder, S.settings.deviceDirsEntry, first = takeFirst(),
                onClick = onOpenFolders, modifier = Modifier.testTag("phone-folders"),
            ) {
                RowValue(if (count == 0) S.design.settingsNotSet else S.settings.deviceDirsCount(count = count))
                RowChevron()
            }
        }
        operatingPace?.let { pace ->
            ListRow(
                EzerIcons.Clock, S.settings.pace, first = takeFirst(),
                onClick = onOpenPace,
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.OPERATING_PACE).testTag("work-pace"),
            ) {
                RowValue(paceName(pace))
                RowChevron()
            }
        }
    }
}

@Composable
private fun ConnectionRows(
    status: SystemStatus,
    rootPresent: Boolean,
    usbCommand: String,
    onCopyUsbCommand: () -> Unit,
    wirelessActions: WirelessActions,
    shizukuActions: ShizukuActions,
    onOpenRoot: () -> Unit,
) {
    var usbOpen by rememberSaveable { mutableStateOf(false) }
    val focusId = LocalFocusTarget.current?.current?.id
    val helper = status.builtinShell
    val shizuku = status.shizuku
    val installed = shizuku.installed || shizuku.running
    // Someone who has Shizuku but is not through with it wants the next step, not a closed row.
    var shizukuOpen by rememberSaveable {
        mutableStateOf(focusId == SettingsFocusKey.SHIZUKU || (installed && !shizuku.ready && helper != BuiltinShellStatus.Running))
    }
    var wirelessOpen by rememberSaveable {
        mutableStateOf(focusId == SettingsFocusKey.WIRELESS || (helper != BuiltinShellStatus.Running && !shizukuOpen))
    }
    GroupLabel(S.settings.phoneConnection)
    GroupCard {
        FoldRow(
            title = S.settings.phoneTransportWireless,
            expanded = wirelessOpen,
            onToggle = { wirelessOpen = !wirelessOpen },
            icon = EzerIcons.Wifi,
            first = true,
            tone = if (status.connectedWirelessly) TileTone.Ok else TileTone.Neutral,
            subtitle = when {
                status.connectedWirelessly -> S.device.phoneConnected
                helper == BuiltinShellStatus.WirelessDebuggingOff -> S.settings.phoneWirelessOff
                status.pairedWirelessly -> S.settings.phoneWirelessPaired
                else -> S.settings.phoneWirelessNotPaired
            },
            bottomBreathingSpace = 0.dp,
            headerModifier = Modifier.testTag("phone-wireless").focusHighlightTarget(SettingsFocusKey.WIRELESS),
        ) { WirelessSteps(status, wirelessActions) }
        FoldRow(
            title = S.settings.phoneStartUsb,
            expanded = usbOpen,
            onToggle = { usbOpen = !usbOpen },
            icon = EzerIcons.Desktop,
            bottomBreathingSpace = 0.dp,
            headerModifier = Modifier.testTag("helper-start-usb"),
        ) {
            Box(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                UsbStartCard(status.helperRestart, usbCommand, onCopyUsbCommand)
            }
        }
        FoldRow(
            title = S.settings.phoneShizukuGroup,
            expanded = shizukuOpen,
            onToggle = { shizukuOpen = !shizukuOpen },
            icon = EzerIcons.Shield,
            tone = if (shizuku.ready) TileTone.Ok else if (shizuku.running) TileTone.Bad else TileTone.Neutral,
            subtitle = when {
                !installed -> S.settings.phoneShizukuNotInstalled
                !shizuku.running -> S.settings.phoneShizukuNotRunning
                !shizuku.permissionGranted -> S.settings.phoneShizukuPermNeeded
                else -> S.settings.phoneShizukuReady
            },
            bottomBreathingSpace = 0.dp,
            headerModifier = Modifier.testTag("phone-shizuku-status").focusHighlightTarget(SettingsFocusKey.SHIZUKU),
        ) { ShizukuSteps(shizuku, helper, shizukuActions) }
        if (rootPresent) ListRow(
            EzerIcons.Key, PhoneSetupCopy.ROOT_GROUP,
            onClick = onOpenRoot, modifier = Modifier.testTag("helper-start-root"),
        ) {
            RowValue(PhoneSetupCopy.ROOT_AVAILABLE)
            RowChevron()
        }
    }
}

@Composable
private fun PhoneOpsStatusCard(
    status: SystemStatus,
    problems: List<Problem>,
    onProblem: (Problem) -> Unit,
) {
    val problem = problems.firstOrNull { it is Problem.SystemTooOld || it is Problem.PhoneHelper || it is Problem.Accessibility }
        ?: problems.firstOrNull { it == Problem.FocusMayLeak }
    if (problem == null) {
        val via = if (status.builtinShell == BuiltinShellStatus.Running) helperChannel(status) else null
        StateCard(
            EzerIcons.Check, S.settings.phoneOpsReady,
            via?.let { S.settings.phoneHelperVia(way = it) }, TileTone.Ok, Modifier.testTag("phone-ops-status").focusHighlightTarget(SettingsFocusKey.ACCESSIBILITY),
        )
        return
    }
    val copy = StatusCopy.banner(problem)
    val calm = problem == Problem.FocusMayLeak ||
        (problem as? Problem.PhoneHelper)?.status == BuiltinShellStatus.Connecting
    val card = Modifier.testTag("phone-ops-status").focusHighlightTarget(SettingsFocusKey.ACCESSIBILITY)
    if (calm) StateCard(EzerIcons.Exclaim, copy.title, copy.detail, TileTone.Neutral, card) {
        EzerButton(copy.link, { onProblem(problem) }, kind = ButtonKind.Tonal, size = ButtonSize.Small)
    } else {
        val fresh = (problem as? Problem.PhoneHelper)?.status == BuiltinShellStatus.NotPaired
        val done = when {
            fresh -> 0
            problem is Problem.PhoneHelper -> 2
            else -> 3
        }
        NotReadyCard(copy.title, copy.detail, if (fresh) S.settings.phoneSetUpAction else copy.link, done, card) { onProblem(problem) }
    }
}

/** What stops phone control, with the way on as wide as the card. The drawing shows how far the setup had come. */
@Composable
private fun NotReadyCard(title: String, detail: String, action: String, done: Int, modifier: Modifier, onClick: () -> Unit) {
    val c = EzerTheme.colors
    EzerCard(modifier.padding(bottom = 12.dp)) {
        Column(Modifier.fillMaxWidth().padding(EzerTheme.rowInset)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, Modifier.semantics { heading() }, style = EzerType.Heading, color = c.ink)
                    Text(detail, style = EzerType.Body, color = c.ink2)
                }
                // Large text needs the whole width.
                if (LocalDensity.current.fontScale < DRAWING_UP_TO) SetupPhone(done, done, EzerTheme.dims.rowMin * 1.9f)
            }
            EzerButton(action, onClick, Modifier.padding(top = 16.dp).fillMaxWidth().testTag("phone-ops-fix"), maxLines = 3)
        }
    }
}

private const val DRAWING_UP_TO = 1.5f

@Composable
internal fun helperChannel(status: SystemStatus): String? = when {
    status.shizuku.ready -> S.settings.phoneTransportShizuku
    status.helperRestart == HelperRestart.Wireless -> S.settings.phoneTransportWireless
    status.helperRestart == HelperRestart.UsbCommand || status.helperRestart == HelperRestart.LocalPort -> S.settings.phoneViaUsb
    else -> null
}
