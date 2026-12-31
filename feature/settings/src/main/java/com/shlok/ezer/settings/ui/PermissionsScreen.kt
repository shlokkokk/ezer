package com.shlok.ezer.settings.ui

import com.shlok.ezer.settings.AutoPermissions
import androidx.compose.runtime.LaunchedEffect
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.shlok.ezer.cap.phone.setup.runViaHelper
import com.shlok.ezer.settings.PermissionLevel
import com.shlok.ezer.settings.PermissionRow
import com.shlok.ezer.settings.SystemPermission
import com.shlok.ezer.settings.SystemPermissions
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.task.TriggerRuntime
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.ui.theme.EzerIcons
import kotlinx.coroutines.launch
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings

@Composable
internal fun PermissionsScreen(
    status: SystemStatus, onBack: () -> Unit, scrollState: ScrollState? = null,
    
    onFix: (Fix) -> Unit = {},
    grantNoticeAccess: suspend () -> Boolean = { false },
) {
    val context = LocalContext.current
    var reads by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { reads++; onPauseOrDispose {} }
    val rows = remember(reads, status) { SystemPermissions.read(context, status) }
    var busy by remember { mutableStateOf<SystemPermission?>(null) }
    val scope = rememberCoroutineScope()
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        reads++
        val refused = result.filterValues { !it }.keys
        if (refused.any { it in SystemPermissions.PHONE }) AutoPermissions.refused(context, SystemPermission.Phone)
        if (refused.any { it in SystemPermissions.CONTACTS }) AutoPermissions.refused(context, SystemPermission.Contacts)
        if (refused.isNotEmpty()) openFirst(context, appDetails(context))
    }

    // Android shows nothing when a granted permission is asked for again, so that tap opens the app's own page instead.
    fun ask(row: PermissionRow, names: Collection<String>) {
        if (row.level == PermissionLevel.On) openFirst(context, appDetails(context)) else request.launch(names.toTypedArray())
    }

    fun fallback(p: SystemPermission, row: PermissionRow) {
        when (p) {
            SystemPermission.Accessibility -> openFirst(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            SystemPermission.Notifications -> onFix(notificationsFix(status))
            SystemPermission.Battery ->
                if (row.level == PermissionLevel.Off) openFirst(context, appDetails(context))
                else openFirst(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appDetails(context))
            SystemPermission.ExactAlarm -> openFirst(context, TriggerRuntime.exactAlarmSettings(context), appDetails(context))
            SystemPermission.NotificationAccess -> openFirst(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            SystemPermission.Phone -> ask(row, SystemPermissions.PHONE)
            SystemPermission.Contacts -> ask(row, SystemPermissions.CONTACTS)
        }
    }

    fun open(row: PermissionRow) {
        val p = row.permission
        if (row.level == PermissionLevel.On) return fallback(p, row)
        busy = p
        scope.launch {
            val done = when (p) {
                SystemPermission.NotificationAccess -> grantNoticeAccess()
                else -> runViaHelper(context, SystemPermissions.grantCommands(context, p))
            }
            busy = null
            reads++
            if (!done) fallback(p, row)
        }
    }

    PageScaffold(S.settings.permissions, onBack, scrollState = scrollState) {
        FooterNote(S.settings.permIntro)
        GroupLabel(S.settings.permGroupWork)
        GroupCard {
            rows.filter { it.permission.always && (it.used || it.permission != SystemPermission.Accessibility) }
                .forEachIndexed { i, row -> PermissionListRow(row, i == 0, busy == row.permission) { open(row) } }
        }
        GroupLabel(S.settings.permGroupFeatures)
        GroupCard(note = S.settings.permUnusedFoot.takeIf { rows.any { !it.used && it.level != PermissionLevel.On } }) {
            rows.filter { !it.permission.always }
                .forEachIndexed { i, row -> PermissionListRow(row, i == 0, busy == row.permission) { open(row) } }
        }
    }
}

@Composable
private fun PermissionListRow(row: PermissionRow, first: Boolean, busy: Boolean, onClick: () -> Unit) {
    val p = row.permission
    ListRow(
        p.icon(), p.title(), subtitle = p.purpose(), first = first,
        onClick = if (busy) null else onClick,
        modifier = Modifier.testTag("perm-" + p.name.lowercase()).focusHighlightTarget(p.focusKey),
    ) {
        when {
            row.lowered > 0 -> RowValue(S.settings.notifLowered(lowered = row.lowered), ValueTone.Warn)
            !row.used && row.level != PermissionLevel.On -> RowValue(S.settings.permUnused)
            row.level == PermissionLevel.On -> RowValue(S.design.stateOn, ValueTone.Ok)
            row.level == PermissionLevel.Partly -> RowValue(S.settings.plansScreenOffBatteryOptimized)
            p == SystemPermission.Battery -> RowValue(S.settings.plansScreenOffBatteryRestricted, ValueTone.Bad)
            else -> RowValue(S.design.stateOff, ValueTone.Warn)
        }
        RowChevron()
    }
}

@Composable
internal fun permissionsSummary(status: SystemStatus): Pair<String, ValueTone> {
    val context = LocalContext.current
    var reads by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { reads++; onPauseOrDispose {} }
    val missing = remember(reads, status) { SystemPermissions.missing(context, status) }
    LaunchedEffect(missing) {
        if (missing.isNotEmpty() && AutoPermissions.of(context) { runViaHelper(context, it) }.run() > 0) reads++
    }
    return when (missing.size) {
        0 -> S.settings.permAllOn to ValueTone.Plain
        1 -> S.settings.permOneOff(name = missing.single().title()) to ValueTone.Warn
        else -> S.settings.permMissing(count = missing.size) to ValueTone.Warn
    }
}

private fun SystemPermission.icon(): ImageVector = when (this) {
    SystemPermission.Accessibility -> EzerIcons.Eye
    SystemPermission.Notifications -> EzerIcons.Bell
    SystemPermission.Battery -> EzerIcons.Leaf
    SystemPermission.ExactAlarm -> EzerIcons.Alarm
    SystemPermission.NotificationAccess -> EzerIcons.Ripple
    SystemPermission.Phone -> EzerIcons.Handset
    SystemPermission.Contacts -> EzerIcons.Book
}

private fun SystemPermission.title(): String = when (this) {
    SystemPermission.Accessibility -> S.settings.a11y
    SystemPermission.Notifications -> S.settings.permNotifications
    SystemPermission.Battery -> S.settings.permBattery
    SystemPermission.ExactAlarm -> S.settings.plansScreenOffAlarm
    SystemPermission.NotificationAccess -> S.settings.permListener
    SystemPermission.Phone -> S.settings.permPhone
    SystemPermission.Contacts -> S.settings.permContacts
}

private fun SystemPermission.purpose(): String = when (this) {
    SystemPermission.Accessibility -> S.settings.permA11ySub
    SystemPermission.Notifications -> S.settings.permNotificationsSub
    SystemPermission.Battery -> S.settings.permBatterySub
    SystemPermission.ExactAlarm -> S.settings.permAlarmSub
    SystemPermission.NotificationAccess -> S.settings.permListenerSub
    SystemPermission.Phone -> S.settings.permPhoneSub
    SystemPermission.Contacts -> S.settings.permContactsSub
}

private fun appDetails(context: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

private fun openFirst(context: Context, vararg intents: Intent) {
    for (intent in intents) {
        try {
            context.startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
}
