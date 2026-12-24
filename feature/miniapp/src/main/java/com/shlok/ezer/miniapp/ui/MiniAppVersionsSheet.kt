package com.shlok.ezer.miniapp.ui

import com.shlok.ezer.diag.EzerLog
import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.shlok.ezer.feature.miniapp.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.core.miniapp.RollbackResult
import com.shlok.ezer.core.miniapp.VersionInfo
import com.shlok.ezer.i18n.uiLocale
import com.shlok.ezer.miniapp.MiniApps
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private class VersionsView(val versions: List<VersionInfo>, val current: Int)

private class SnapshotAsk(val version: Int, val atMs: Long, val newerRows: Int)

@Composable
fun MiniAppVersionsSheet(appId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val mini = remember { MiniApps.get(context) }
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    val view by produceState<VersionsView?>(null, reload) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val entry = mini.store.entry(appId) ?: return@runCatching null
                VersionsView(mini.store.versions(appId).sortedByDescending { it.version }, entry.version)
            }.getOrNull()
        }
    }
    var busy by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<SnapshotAsk?>(null) }

    val resources = androidx.compose.ui.platform.LocalResources.current
    fun use(version: Int, useSnapshot: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { mini.rollback(appId, version, useSnapshot) }
                    .onFailure { if (it is CancellationException) throw it; EzerLog.w(TAG, "rollback $appId to $version", it) }.getOrNull()
            }
            busy = false
            when (result) {
                RollbackResult.Done -> Toast.makeText(context, resources.getString(R.string.miniapp_version_done, version), Toast.LENGTH_SHORT).show()
                is RollbackResult.NeedsSnapshot -> ask = SnapshotAsk(version, result.atMs, result.newerRows)
                RollbackResult.NoSnapshot -> Toast.makeText(context, R.string.miniapp_version_no_snapshot, Toast.LENGTH_LONG).show()
                null -> Toast.makeText(context, R.string.miniapp_version_failed, Toast.LENGTH_SHORT).show()
            }
            reload++
        }
    }

    MiniAppSheet(stringResource(R.string.miniapp_menu_versions), "miniapp-versions", onDismiss) {
        val v = view ?: return@MiniAppSheet
        v.versions.forEachIndexed { i, info ->
            ListRow(
                null, stringResource(R.string.miniapp_version_n, info.version),
                subtitle = listOf(shortTime(info.atMs), info.note.trim()).filter { it.isNotEmpty() }.joinToString("\n"),
                first = i == 0, modifier = Modifier.testTag("miniapp-version-${info.version}"),
            ) {
                if (info.version == v.current) RowValue(stringResource(R.string.miniapp_version_current))
                else EzerButton(
                    stringResource(R.string.miniapp_version_use), { use(info.version, useSnapshot = false) },
                    Modifier.testTag("miniapp-version-use-${info.version}"), kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !busy,
                )
            }
        }
    }

    ask?.let { a ->
        EzerDialog(
            onDismissRequest = { ask = null },
            modifier = Modifier.testTag("miniapp-version-restore"),
            title = { Text(stringResource(R.string.miniapp_version_restore_title)) },
            text = { Text(stringResource(R.string.miniapp_version_restore_body, shortTime(a.atMs), a.newerRows)) },
            confirmButton = {
                TextButton({ ask = null; use(a.version, useSnapshot = true) }, Modifier.testTag("miniapp-version-restore-yes")) {
                    Text(stringResource(R.string.miniapp_version_restore_confirm), color = EzerTheme.colors.bad)
                }
            },
            dismissButton = { TextButton({ ask = null }) { Text(stringResource(DesignR.string.cancel)) } },
        )
    }
}

private const val TAG = "MiniAppVersions"

internal fun shortTime(ms: Long): String = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withLocale(uiLocale())
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))
