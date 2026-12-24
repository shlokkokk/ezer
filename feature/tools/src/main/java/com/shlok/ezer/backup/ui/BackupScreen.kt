package com.shlok.ezer.backup.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.shlok.ezer.feature.tools.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.backup.BackupImportMode
import com.shlok.ezer.backup.BackupManifest
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.StateCard
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import java.time.LocalDate

/**
 * Backup & data: export everything to a plain ZIP file, or restore from one.
 *
 * The ZIP is not encrypted on purpose: it is a simple file the user hands to the new install.
 * It contains all secrets in plaintext, so the screen warns to keep it private and delete it
 * after importing. Export only works while this install is still installed: only it holds
 * the KeyStore keys that can decrypt the data. After an import the app must restart, because
 * providers, chats and memory are loaded once at startup and cached in memory; the root shows
 * [BackupRestoredDialog] from the moment an import succeeds until the app is closed.
 */
@Composable
fun BackupScreen(onBack: () -> Unit, clearWebData: suspend () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vm = remember(context.applicationContext, scope) {
        BackupViewModel(AndroidBackupGateway(context.applicationContext), scope)
    }
    val ui by vm.state.collectAsStateWithLifecycle()
    var showContents by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportBackup(uri)
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importBackup(uri, BackupImportMode.UNCONFIRMED)
    }

    PageScaffold(stringResource(DesignR.string.backup_title), onBack) {
        GroupCard(note = stringResource(R.string.backup_restart_note)) {
            ListRow(
                EzerIcons.Share, stringResource(R.string.backup_export), stringResource(R.string.backup_export_sub),
                first = true, onClick = {
                    if (!ui.isBusy) {
                        val name = "ezer-backup-${com.shlok.ezer.platform.AppInfo.of(context).versionName}-${LocalDate.now()}.zip"
                        exportLauncher.launch(name)
                    }
                },
            ) { RowChevron() }
            ListRow(
                EzerIcons.Download, stringResource(R.string.backup_import),
                onClick = { if (!ui.isBusy) importLauncher.launch(arrayOf("application/zip")) },
            ) { RowChevron() }
            ListRow(EzerIcons.Info, stringResource(R.string.backup_included_label), onClick = { showContents = true }) { RowChevron() }
        }

        val sizeSpring = remember { spring<IntSize>(dampingRatio = 0.8f, stiffness = 380f) }
        val alphaSpring = remember { spring<Float>(dampingRatio = 1f, stiffness = 1600f) }

        AnimatedVisibility(
            visible = ui.busyOperation != null,
            enter = fadeIn(alphaSpring) + expandVertically(sizeSpring),
            exit = fadeOut(alphaSpring) + shrinkVertically(sizeSpring),
        ) {
            ui.busyOperation?.let { op ->
                Column {
                    Spacer(Modifier.height(12.dp))
                    BackupProgressCard(op)
                }
            }
        }

        AnimatedVisibility(
            visible = ui.notice != null,
            enter = fadeIn(alphaSpring) + expandVertically(sizeSpring),
            exit = fadeOut(alphaSpring) + shrinkVertically(sizeSpring),
        ) {
            ui.notice?.let { notice ->
                Column {
                    Spacer(Modifier.height(12.dp))
                    BackupNoticeCard(notice, onDismiss = vm::dismissNotice)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        StorageSection(clearWebData)
    }

    if (showContents) {
        EzerDialog(
            onDismissRequest = { showContents = false },
            title = { Text(stringResource(R.string.backup_included_label)) },
            text = {
                Text(stringResource(R.string.backup_included_body) + "\n\n" + stringResource(R.string.backup_excluded_body))
            },
            confirmButton = { TextButton({ showContents = false }) { Text(stringResource(DesignR.string.ok_got_it)) } },
        )
    }

    ui.pendingImport?.let { pending ->
        val replaceAll = pending.mode == BackupImportMode.REPLACE_ALL
        val title = if (replaceAll) R.string.backup_import_confirm_title else R.string.backup_overwrite_confirm_title
        val body = if (replaceAll) R.string.backup_import_confirm_body else R.string.backup_overwrite_confirm_body
        val action = if (replaceAll) R.string.backup_replace else R.string.backup_overwrite
        EzerDialog(
            onDismissRequest = vm::dismissPendingImport,
            title = { Text(stringResource(title)) },
            text = { Text(stringResource(body)) },
            confirmButton = {
                TextButton(vm::confirmPendingImport) { Text(stringResource(action)) }
            },
            dismissButton = {
                TextButton(vm::dismissPendingImport) {
                    Text(stringResource(DesignR.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun BackupProgressCard(operation: BackupOperation) {
    val title = stringResource(
        if (operation == BackupOperation.EXPORT) R.string.backup_exporting else R.string.backup_importing,
    )
    StateCard(
        icon = if (operation == BackupOperation.EXPORT) EzerIcons.Share else EzerIcons.Download,
        title = title,
        subtitle = stringResource(R.string.backup_working_sub),
        tone = TileTone.Neutral,
        trailing = {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = EzerTheme.colors.ink2,
            )
        },
    )
}

@Composable
private fun BackupNoticeCard(notice: BackupNotice, onDismiss: () -> Unit) {
    val (title, subtitle) = noticeText(notice.kind)
    StateCard(
        icon = if (notice.isSuccess) EzerIcons.Check else EzerIcons.Info,
        title = title,
        subtitle = subtitle,
        tone = if (notice.isSuccess) TileTone.Ok else TileTone.Bad,
        trailing = {
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = EzerIcons.Close,
                    contentDescription = stringResource(R.string.backup_dismiss),
                    modifier = Modifier.size(18.dp),
                    tint = EzerTheme.colors.ink3,
                )
            }
        },
    )
}

@Composable
private fun noticeText(kind: BackupNoticeKind): Pair<String, String> = when (kind) {
    is BackupNoticeKind.Exported -> {
        val detail = if (kind.skipped > 0) {
            stringResource(R.string.backup_exported_skipped, kind.count, kind.skipped)
        } else {
            stringResource(R.string.backup_exported, kind.count)
        }
        stringResource(R.string.backup_exported_title) to detail
    }
    is BackupNoticeKind.ExportTooLarge -> {
        stringResource(R.string.backup_too_large_title) to stringResource(R.string.backup_export_too_large, kind.limitMb)
    }
    BackupNoticeKind.ExportFailed -> {
        stringResource(R.string.backup_export_failed_title) to stringResource(R.string.backup_export_failed)
    }
    is BackupNoticeKind.ImportTooLarge -> {
        stringResource(R.string.backup_too_large_title) to stringResource(R.string.backup_import_too_large, kind.limitMb)
    }
    BackupNoticeKind.ImportFromNewerApp -> {
        stringResource(R.string.backup_from_newer_app_title) to stringResource(R.string.backup_from_newer_app)
    }
    is BackupNoticeKind.ImportFailed -> {
        stringResource(R.string.backup_import_failed_title) to (kind.detail ?: stringResource(R.string.backup_import_failed))
    }
}

/**
 * Import done: show what came back, then close the app so the fresh data loads.
 *
 * Closing Ezer is the only way out: there is no Cancel, and neither a tap outside nor the back button
 * dismisses this dialog, because the process still holds the pre-import providers, chats and projects
 * (see [BackupRestoreGate]). Shown by the root above every page, so no page can be reached behind it.
 */
@Composable
fun BackupRestoredDialog(manifest: BackupManifest, onCloseApp: () -> Unit) {
    val context = LocalContext.current
    EzerDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.backup_imported_title)) },
        text = {
            Column {
                Text(stringResource(R.string.backup_imported_body, manifest.entries.size))
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.backup_after_import_body))
            }
        },
        confirmButton = {
            TextButton(onCloseApp) { Text(stringResource(R.string.backup_close_app)) }
        },
    )
}
