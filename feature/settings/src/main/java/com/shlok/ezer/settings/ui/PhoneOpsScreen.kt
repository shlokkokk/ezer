package com.shlok.ezer.settings.ui

import com.shlok.ezer.contracts.SettingsFocusKey
import com.shlok.ezer.cap.phone.setup.PhoneSetupCopy
import com.shlok.ezer.ui.components.EzerSwitch
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Box
import com.shlok.ezer.ui.components.StateCard
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.padding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import com.shlok.ezer.core.device.shell.HelperRestart
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.settings.Problem
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.ui.components.FoldRow
import com.shlok.ezer.ui.components.LocalFocusTarget
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.core.cap.phone.OperatingPace
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.settings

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
    phoneControlPaused: Boolean = false,
    onPhoneControlPaused: ((Boolean) -> Unit)? = null,
    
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
        PhoneOpsStatusCard(status, check.problems, onProblem, phoneControlPaused, onPhoneControlPaused)
        if (modern && onPhoneControlPaused != null) {
            GroupCard(Modifier.padding(top = 12.dp)) {
                val label = S.settings.phoneControlPause
                ListRow(
                    EzerIcons.Shield, label, S.settings.phoneControlPauseSub, first = true,
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.PHONE_CONTROL_PAUSED).testTag("phone-control-pause"),
                ) {
                    EzerSwitch(phoneControlPaused, onPhoneControlPaused, Modifier.semantics { contentDescription = label })
                }
            }
        }
        if (modern) {
            Spacer(Modifier.height(12.dp))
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
    var open by rememberSaveable {
        mutableStateOf(status.builtinShell != BuiltinShellStatus.Running || focusId == SettingsFocusKey.WIRELESS || focusId == SettingsFocusKey.SHIZUKU)
    }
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
    GroupCard {
        FoldRow(
            title = S.settings.phoneConnection,
            expanded = open,
            onToggle = { open = !open },
            icon = EzerIcons.Globe,
            trailingText = if (helper == BuiltinShellStatus.Running) helperChannel(status) else null,
            first = true,
            bottomBreathingSpace = 0.dp,
            headerModifier = Modifier.testTag("phone-connection"),
        ) {
        FoldRow(
            title = S.settings.phoneTransportWireless,
            expanded = wirelessOpen,
            onToggle = { wirelessOpen = !wirelessOpen },
            icon = EzerIcons.Globe,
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
}

@Composable
private fun PhoneOpsStatusCard(
    status: SystemStatus,
    problems: List<Problem>,
    onProblem: (Problem) -> Unit,
    phoneControlPaused: Boolean = false,
    onPhoneControlPaused: ((Boolean) -> Unit)? = null,
) {
    if (phoneControlPaused) {
        StateCard(
            EzerIcons.Shield, S.settings.bannerPaused,
            S.settings.phoneControlPausedDetail, TileTone.Neutral,
            Modifier.testTag("phone-ops-status").focusHighlightTarget(SettingsFocusKey.ACCESSIBILITY),
        ) {
            onPhoneControlPaused?.let { change ->
                EzerButton(S.settings.phoneControlResume, { change(false) }, kind = ButtonKind.Tonal, size = ButtonSize.Small)
            }
        }
        return
    }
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
    StateCard(
        EzerIcons.Exclaim, copy.title, copy.detail, if (calm) TileTone.Neutral else TileTone.Bad,
        Modifier.testTag("phone-ops-status").focusHighlightTarget(SettingsFocusKey.ACCESSIBILITY),
    ) {
        EzerButton(copy.link, { onProblem(problem) }, kind = ButtonKind.Tonal, size = ButtonSize.Small)
    }
}

@Composable
internal fun helperChannel(status: SystemStatus): String? = when {
    status.shizuku.ready -> S.settings.phoneTransportShizuku
    status.helperRestart == HelperRestart.Wireless -> S.settings.phoneTransportWireless
    status.helperRestart == HelperRestart.UsbCommand || status.helperRestart == HelperRestart.LocalPort -> S.settings.phoneViaUsb
    else -> null
}
