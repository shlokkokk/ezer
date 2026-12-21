package com.shlok.ezer.settings.ui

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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.shlok.ezer.EzerApp
import com.shlok.ezer.R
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

@Composable
internal fun PermissionsScreen(
    status: SystemStatus, onBack: () -> Unit, scrollState: ScrollState? = null,
    
    onFix: (Fix) -> Unit = {},
) {
    val context = LocalContext.current
    var reads by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { reads++; onPauseOrDispose {} }
    val rows = remember(reads, status) { SystemPermissions.read(context, status) }
    var busy by remember { mutableStateOf<SystemPermission?>(null) }
    val scope = rememberCoroutineScope()
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        reads++
        if (result.isNotEmpty() && result.values.any { !it }) openFirst(context, appDetails(context))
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
            SystemPermission.Phone -> request.launch(SystemPermissions.PHONE.toTypedArray())
            SystemPermission.Contacts -> request.launch(SystemPermissions.CONTACTS.toTypedArray())
        }
    }

    fun open(row: PermissionRow) {
        val p = row.permission
        if (row.level == PermissionLevel.On) return fallback(p, row)
        busy = p
        scope.launch {
            val done = when (p) {
                SystemPermission.NotificationAccess -> {
                    com.shlok.ezer.proactive.ProactiveRuntime.of(context).grantViaHelper()
                    com.shlok.ezer.proactive.ProactiveRuntime.of(context).authorized()
                }
                else -> SystemPermissions.grantViaHelper(context, p)
            }
            busy = null
            reads++
            if (!done) fallback(p, row)
        }
    }

    PageScaffold(stringResource(R.string.settings_permissions), onBack, scrollState = scrollState) {
        FooterNote(stringResource(R.string.perm_intro))
        GroupLabel(stringResource(R.string.perm_group_work))
        GroupCard {
            rows.filter { it.permission.always && (it.used || it.permission != SystemPermission.Accessibility) }
                .forEachIndexed { i, row -> PermissionListRow(row, i == 0, busy == row.permission) { open(row) } }
        }
        GroupLabel(stringResource(R.string.perm_group_features))
        GroupCard(note = stringResource(R.string.perm_unused_foot).takeIf { rows.any { !it.used && it.level != PermissionLevel.On } }) {
            rows.filter { !it.permission.always }
                .forEachIndexed { i, row -> PermissionListRow(row, i == 0, busy == row.permission) { open(row) } }
        }
    }
}

@Composable
private fun PermissionListRow(row: PermissionRow, first: Boolean, busy: Boolean, onClick: () -> Unit) {
    val p = row.permission
    ListRow(
        p.icon(), stringResource(p.title()), subtitle = stringResource(p.purpose()), first = first,
        onClick = if (busy) null else onClick,
        modifier = Modifier.testTag("perm-" + p.name.lowercase()).focusHighlightTarget(p.focusKey),
    ) {
        when {
            row.lowered > 0 -> RowValue(pluralStringResource(R.plurals.notif_lowered, row.lowered, row.lowered), ValueTone.Warn)
            !row.used && row.level != PermissionLevel.On -> RowValue(stringResource(R.string.perm_unused))
            row.level == PermissionLevel.On -> RowValue(stringResource(R.string.state_on), ValueTone.Ok)
            row.level == PermissionLevel.Partly -> RowValue(stringResource(R.string.plans_screen_off_battery_optimized))
            p == SystemPermission.Battery -> RowValue(stringResource(R.string.plans_screen_off_battery_restricted), ValueTone.Bad)
            else -> RowValue(stringResource(R.string.state_off), ValueTone.Warn)
        }
        RowChevron()
    }
}

@Composable
internal fun permissionsSummary(status: SystemStatus): Pair<String, ValueTone> {
    val context = LocalContext.current
    var reads by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { reads++; onPauseOrDispose {} }
    val missing = remember(reads, status) { SystemPermissions.missing(context, status).size }
    return if (missing == 0) stringResource(R.string.perm_all_on) to ValueTone.Plain
    else pluralStringResource(R.plurals.perm_missing, missing, missing) to ValueTone.Warn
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

private fun SystemPermission.title(): Int = when (this) {
    SystemPermission.Accessibility -> R.string.settings_a11y
    SystemPermission.Notifications -> R.string.perm_notifications
    SystemPermission.Battery -> R.string.perm_battery
    SystemPermission.ExactAlarm -> R.string.plans_screen_off_alarm
    SystemPermission.NotificationAccess -> R.string.perm_listener
    SystemPermission.Phone -> R.string.perm_phone
    SystemPermission.Contacts -> R.string.perm_contacts
}

private fun SystemPermission.purpose(): Int = when (this) {
    SystemPermission.Accessibility -> R.string.perm_a11y_sub
    SystemPermission.Notifications -> R.string.perm_notifications_sub
    SystemPermission.Battery -> R.string.perm_battery_sub
    SystemPermission.ExactAlarm -> R.string.perm_alarm_sub
    SystemPermission.NotificationAccess -> R.string.perm_listener_sub
    SystemPermission.Phone -> R.string.perm_phone_sub
    SystemPermission.Contacts -> R.string.perm_contacts_sub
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
