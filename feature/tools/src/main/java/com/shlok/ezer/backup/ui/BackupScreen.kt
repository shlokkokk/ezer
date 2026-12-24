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
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.shlok.ezer.backup.BackupImportMode
import com.shlok.ezer.backup.BackupManifest
import com.shlok.ezer.ui.components.LocalOwnerCheck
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
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.tools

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
fun BackupScreen(onBack: () -> Unit, exportAll: @Composable () -> Unit = {}, clearWebData: suspend () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vm = remember(context.applicationContext, scope) {
        BackupViewModel(AndroidBackupGateway(context.applicationContext), scope)
    }
    val ui by vm.state.collectAsStateWithLifecycle()
    val owner = LocalOwnerCheck.current
    var showContents by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportBackup(uri)
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importBackup(uri, BackupImportMode.UNCONFIRMED)
    }

    PageScaffold(S.design.backupTitle, onBack) {
        GroupCard(note = S.tools.backupRestartNote) {
            ListRow(
                EzerIcons.Share, S.tools.backupExport, S.tools.backupExportSub,
                first = true, onClick = {
                    if (!ui.isBusy) {
                        val name = "ezer-backup-${com.shlok.ezer.platform.AppInfo.of(context).versionName}-${LocalDate.now()}.zip"
                        owner.ask(S.tools.backupOwnerWhy, always = false) { exportLauncher.launch(name) }
                    }
                },
            ) { RowChevron() }
            ListRow(
                EzerIcons.Download, S.tools.backupImport,
                onClick = { if (!ui.isBusy) importLauncher.launch(arrayOf("application/zip")) },
            ) { RowChevron() }
            ListRow(EzerIcons.Info, S.tools.backupIncludedLabel, onClick = { showContents = true }) { RowChevron() }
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
        exportAll()

        Spacer(Modifier.height(12.dp))
        StorageSection(clearWebData)
    }

    if (showContents) {
        EzerDialog(
            onDismissRequest = { showContents = false },
            title = { Text(S.tools.backupIncludedLabel) },
            text = {
                Text(S.tools.backupIncludedBody + "\n\n" + S.tools.backupExcludedBody)
            },
            confirmButton = { TextButton({ showContents = false }) { Text(S.design.okGotIt) } },
        )
    }

    ui.pendingImport?.let { pending ->
        val replaceAll = pending.mode == BackupImportMode.REPLACE_ALL
        val title = if (replaceAll) S.tools.backupImportConfirmTitle else S.tools.backupOverwriteConfirmTitle
        val body = if (replaceAll) S.tools.backupImportConfirmBody else S.tools.backupOverwriteConfirmBody
        val action = if (replaceAll) S.tools.backupReplace else S.tools.backupOverwrite
        EzerDialog(
            onDismissRequest = vm::dismissPendingImport,
            danger = true,
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(vm::confirmPendingImport) { Text(action) }
            },
            dismissButton = {
                TextButton(vm::dismissPendingImport) {
                    Text(S.design.cancel)
                }
            },
        )
    }
}

@Composable
private fun BackupProgressCard(operation: BackupOperation) {
    val title = (if (operation == BackupOperation.EXPORT) S.tools.backupExporting else S.tools.backupImporting)
    StateCard(
        icon = if (operation == BackupOperation.EXPORT) EzerIcons.Share else EzerIcons.Download,
        title = title,
        subtitle = S.tools.backupWorkingSub,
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
                    contentDescription = S.tools.backupDismiss,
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
            S.tools.backupExportedSkipped(count = kind.count, skipped = kind.skipped)
        } else {
            S.tools.backupExported(count = kind.count)
        }
        S.tools.backupExportedTitle to detail
    }
    is BackupNoticeKind.ExportTooLarge -> {
        S.tools.backupTooLargeTitle to S.tools.backupExportTooLarge(most = kind.limitMb)
    }
    BackupNoticeKind.ExportFailed -> {
        S.tools.backupExportFailedTitle to S.tools.backupExportFailed
    }
    is BackupNoticeKind.ImportTooLarge -> {
        S.tools.backupTooLargeTitle to S.tools.backupImportTooLarge(most = kind.limitMb)
    }
    BackupNoticeKind.ImportFromNewerApp -> {
        S.tools.backupFromNewerAppTitle to S.tools.backupFromNewerApp
    }
    is BackupNoticeKind.ImportFailed -> {
        S.tools.backupImportFailedTitle to (kind.detail ?: S.tools.backupImportFailed)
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
        title = { Text(S.tools.backupImportedTitle) },
        text = {
            Column {
                Text(S.tools.backupImportedBody(count = manifest.entries.size))
                Spacer(Modifier.height(8.dp))
                Text(S.tools.backupAfterImportBody)
            }
        },
        confirmButton = {
            TextButton(onCloseApp) { Text(S.tools.backupCloseApp) }
        },
    )
}
