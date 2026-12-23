package com.shlok.ezer.settings.ui

import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.cap.phone.setup.PhoneSetupCopy
import com.shlok.ezer.ui.components.EzerSwitch
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.shlok.ezer.R
import com.shlok.ezer.feature.tools.R as ToolsR
import com.shlok.ezer.device.R as DeviceR
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Box
import com.shlok.ezer.ui.components.StateCard
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.padding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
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

@Composable
fun PhoneOpsScreen(
    status: SystemStatus,
    androidRelease: String,
    onProblem: (Problem) -> Unit,
    onBack: () -> Unit,
    onRefreshShizuku: () -> Unit = {},
    
    onRepair: () -> Unit = {},
    rootPresent: Boolean = false,
    
    usbCommand: String = "",
    onCopyUsbCommand: () -> Unit = {},
    onGrantShizuku: () -> Unit = {},
    onOpenShizukuGuide: () -> Unit = {},
    onOpenRoot: () -> Unit = {},
    
    splashSkip: Boolean = true,
    onSplashSkip: ((Boolean) -> Unit)? = null,
    
    folders: List<String>? = null,
    onOpenFolders: () -> Unit = {},
    
    onOpenSelfCheck: () -> Unit = {},
    
    blockedApps: Int? = null,
    onOpenAppAccess: () -> Unit = {},
    
    operatingPace: OperatingPace? = null,
    onOpenPace: () -> Unit = {},
    
    pocketAvailable: Boolean = false,
    
    screenOff: (@Composable () -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { onRefreshShizuku() }
    val check = Prerequisites.check(status, hasMainModel = true)
    PageScaffold(stringResource(DeviceR.string.settings_phone_ops), onBack, scrollState = scrollState) {
        val modern = status.sdkInt >= Prerequisites.MIN_SDK
        PhoneOpsStatusCard(status, check.problems, onProblem)
        if (modern) {
            Spacer(Modifier.height(12.dp))
            ConnectionRows(status, rootPresent, usbCommand, onCopyUsbCommand, onRepair, onGrantShizuku, onOpenShizukuGuide, onOpenRoot)
        }
        WorkRows(
            blockedApps.takeIf { modern }, onOpenAppAccess, folders, onOpenFolders,
            operatingPace.takeIf { modern }, onOpenPace, modern && pocketAvailable,
        )
        screenOff?.invoke()
        val splash = if (modern) onSplashSkip else null
        if (splash != null || modern) GroupCard(Modifier.padding(top = 12.dp)) {
            var first = true
            fun takeFirst(): Boolean = first.also { first = false }
            splash?.let { change ->
                val label = stringResource(R.string.settings_splash_skip)
                ListRow(
                    EzerIcons.TouchControl, label, stringResource(R.string.settings_splash_skip_sub), first = takeFirst(),
                    onClick = { change(!splashSkip) },
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.SPLASH_SKIP),
                ) {
                    EzerSwitch(splashSkip, change, Modifier.semantics { contentDescription = label })
                }
            }
            if (modern) {
                ListRow(
                    EzerIcons.ListChecks, stringResource(ToolsR.string.selfcheck_title), first = takeFirst(),
                    onClick = onOpenSelfCheck, modifier = Modifier.testTag("phone-self-check"),
                ) { RowChevron() }
            }
        }
    }
}

@Composable
private fun WorkRows(
    blockedApps: Int?, onOpenAppAccess: () -> Unit,
    folders: List<String>?, onOpenFolders: () -> Unit,
    operatingPace: OperatingPace?, onOpenPace: () -> Unit,
    pocketAvailable: Boolean,
) {
    if (blockedApps == null && folders == null && operatingPace == null) return
    GroupLabel(stringResource(R.string.phone_ops_group_work))
    GroupCard(note = if (pocketAvailable) stringResource(R.string.pocket_mode_summary) else null) {
        var first = true
        fun takeFirst(): Boolean = first.also { first = false }
        blockedApps?.let { n ->
            ListRow(EzerIcons.Apps, stringResource(R.string.appaccess_title), first = takeFirst(), onClick = onOpenAppAccess, modifier = Modifier.testTag("phone-app-access")) {
                if (n > 0) RowValue(stringResource(R.string.appaccess_blocked_count, n))
                RowChevron()
            }
        }
        folders?.size?.let { count ->
            ListRow(
                EzerIcons.Folder, stringResource(R.string.device_dirs_entry), first = takeFirst(),
                onClick = onOpenFolders, modifier = Modifier.testTag("phone-folders"),
            ) {
                RowValue(if (count == 0) stringResource(DesignR.string.settings_not_set) else pluralStringResource(R.plurals.device_dirs_count, count, count))
                RowChevron()
            }
        }
        operatingPace?.let { pace ->
            ListRow(
                EzerIcons.Clock, stringResource(R.string.settings_pace), first = takeFirst(),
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
    onRepair: () -> Unit,
    onGrantShizuku: () -> Unit,
    onOpenShizukuGuide: () -> Unit,
    onOpenRoot: () -> Unit,
) {
    var usbOpen by rememberSaveable { mutableStateOf(false) }
    val focusId = LocalFocusTarget.current?.current?.id
    var open by rememberSaveable {
        mutableStateOf(status.builtinShell != BuiltinShellStatus.Running || focusId == SettingsFocusKey.WIRELESS || focusId == SettingsFocusKey.SHIZUKU)
    }
    val helper = status.builtinShell
    val paired = status.wirelessPaired ?: (helper != BuiltinShellStatus.NotPaired)
    val shizuku = status.shizuku
    val installed = shizuku.installed || shizuku.running
    GroupCard {
        FoldRow(
            title = stringResource(R.string.phone_connection),
            expanded = open,
            onToggle = { open = !open },
            icon = EzerIcons.Globe,
            trailingText = if (helper == BuiltinShellStatus.Running) helperChannel(status) else null,
            first = true,
            bottomBreathingSpace = 0.dp,
            headerModifier = Modifier.testTag("phone-connection"),
        ) {
        ListRow(
            EzerIcons.Globe, stringResource(R.string.phone_transport_wireless), onClick = onRepair,
            modifier = Modifier.testTag("phone-wireless").focusHighlightTarget(SettingsFocusKey.WIRELESS),
        ) {
            RowValue(
                when {
                    helper == BuiltinShellStatus.WirelessDebuggingOff -> stringResource(R.string.phone_wireless_off)
                    paired -> stringResource(R.string.phone_wireless_paired)
                    else -> stringResource(R.string.phone_wireless_not_paired)
                },
                if (paired || helper == BuiltinShellStatus.Running) ValueTone.Plain else ValueTone.Bad,
            )
            RowChevron()
        }
        ListRow(
            EzerIcons.Desktop, stringResource(R.string.phone_start_usb),
            onClick = { usbOpen = !usbOpen }, modifier = Modifier.testTag("helper-start-usb"),
        ) { RowChevron() }
        if (usbOpen) {
            Box(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                UsbStartCard(status.helperRestart, usbCommand, onCopyUsbCommand)
            }
        }
        val bad = !shizuku.ready && shizuku.running
        ListRow(
            EzerIcons.Shield, stringResource(R.string.phone_shizuku_group),
            tone = if (shizuku.ready) TileTone.Ok else if (bad) TileTone.Bad else TileTone.Neutral,
            onClick = if (installed) onGrantShizuku else onOpenShizukuGuide,
            modifier = Modifier.testTag("phone-shizuku-status").focusHighlightTarget(SettingsFocusKey.SHIZUKU),
        ) {
            RowValue(
                stringResource(
                    when {
                        !installed -> R.string.phone_shizuku_not_installed
                        !shizuku.running -> R.string.phone_shizuku_not_running
                        !shizuku.permissionGranted -> R.string.phone_shizuku_perm_needed
                        else -> R.string.phone_shizuku_ready
                    }
                ),
                when {
                    shizuku.ready -> ValueTone.Ok
                    bad -> ValueTone.Bad
                    else -> ValueTone.Plain
                },
            )
            RowChevron()
        }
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
private fun PhoneOpsStatusCard(status: SystemStatus, problems: List<Problem>, onProblem: (Problem) -> Unit) {
    val problem = problems.firstOrNull { it is Problem.SystemTooOld || it is Problem.PhoneHelper || it is Problem.Accessibility }
        ?: problems.firstOrNull { it == Problem.FocusMayLeak }
    if (problem == null) {
        val via = if (status.builtinShell == BuiltinShellStatus.Running) helperChannel(status) else null
        StateCard(
            EzerIcons.Check, stringResource(R.string.phone_ops_ready),
            via?.let { stringResource(R.string.phone_helper_via, it) }, TileTone.Ok, Modifier.testTag("phone-ops-status").focusHighlightTarget(SettingsFocusKey.ACCESSIBILITY),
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
    status.shizuku.ready -> stringResource(R.string.phone_transport_shizuku)
    status.helperRestart == HelperRestart.Wireless -> stringResource(R.string.phone_transport_wireless)
    status.helperRestart == HelperRestart.UsbCommand || status.helperRestart == HelperRestart.LocalPort -> stringResource(R.string.phone_via_usb)
    else -> null
}
