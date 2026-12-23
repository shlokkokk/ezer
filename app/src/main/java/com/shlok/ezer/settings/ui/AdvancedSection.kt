package com.shlok.ezer.settings.ui

import com.shlok.ezer.R
import com.shlok.ezer.i18n.tr
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.cap.sandbox.SandboxStatus
import com.shlok.ezer.cap.sandbox.RootfsInstaller
import com.shlok.ezer.cap.sandbox.RuntimePreparer
import com.shlok.ezer.cap.sandbox.SandboxState
import kotlinx.coroutines.launch
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.cap.sandbox.SandboxUsage
import com.shlok.ezer.cap.sandbox.SandboxUsageReader
import com.shlok.ezer.cap.sandbox.WorkspaceConversation
import com.shlok.ezer.cap.sandbox.WorkspaceProject
import com.shlok.ezer.cap.sandbox.WorkspaceKey
import com.shlok.ezer.cap.sandbox.WorkspaceUsage
import com.shlok.ezer.cap.sandbox.workspaceKeyOf
import com.shlok.ezer.ui.terminal.TerminalLauncher
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import com.shlok.ezer.contracts.ConversationOps

object SandboxCopy {
    val NETWORK_TITLE: String get() = tr(R.string.sandbox_network)
    val NETWORK_SUBTITLE: String get() = tr(R.string.sandbox_network_sub)
    val USAGE_TITLE: String get() = tr(R.string.sandbox_usage)
    val CLEAR: String get() = tr(R.string.sandbox_usage_clear)
    val CLEAR_ALL: String get() = tr(R.string.sandbox_usage_clear_all)
    val CLEAR_ALL_TITLE: String get() = tr(R.string.sandbox_usage_clear_all_title)
    val CLEAR_ALL_BODY: String get() = tr(R.string.sandbox_usage_clear_all_body)

    fun clearBody(w: WorkspaceUsage, plainTitle: (String) -> String): String =
        tr(R.string.sandbox_usage_clear_body, workspaceTitle(w, plainTitle))

    
    fun workspaceTitle(w: WorkspaceUsage, plainTitle: (String) -> String): String {
        val name = w.title?.let(plainTitle)?.takeIf(String::isNotBlank) ?: tr(R.string.sandbox_usage_deleted_chat)
        return if (w.projectId != null) "${tr(R.string.chat_project_shared)} · $name" else name
    }

    
    fun usageRows(u: SandboxUsage): List<Pair<String, Long>> = listOf(
        tr(R.string.sandbox_usage_runtime) to u.runtime,
        tr(R.string.sandbox_usage_skills) to u.skills,
    )

    fun total(u: SandboxUsage): String = tr(R.string.sandbox_usage_total_value, size(u.total))

    
    fun size(bytes: Long): String = when {
        bytes >= (1L shl 30) - (1L shl 20) / 20 -> "%.1f GB".format(Locale.ROOT, bytes.toDouble() / (1L shl 30))
        bytes >= (1L shl 20) - 512 -> "%.1f MB".format(Locale.ROOT, bytes.toDouble() / (1L shl 20))
        bytes >= 1L shl 10 -> "%.0f KB".format(Locale.ROOT, bytes.toDouble() / (1L shl 10))
        else -> "$bytes B"
    }
    val ISOLATION_UNAVAILABLE: String get() = tr(R.string.sandbox_isolation_unavailable)
    val RESET_TITLE: String get() = tr(R.string.sandbox_reset_title)
    val RESET_BODY: String get() = tr(R.string.sandbox_reset_body)

    
    fun resetSubtitle(s: SandboxStatus): String = when (s) {
        is SandboxStatus.Installing -> tr(R.string.runtime_preparing)
        is SandboxStatus.Broken -> tr(R.string.sandbox_broken, s.reason)
        else -> tr(R.string.sandbox_reset_sub)
    }
}

@Composable
fun AdvancedSettings() {
    val context = LocalContext.current
    val state = remember { SandboxState.get(context) }
    val status by state.status.collectAsState()
    var network by remember { mutableStateOf(state.networkAllowed) }
    val conversations = remember { ConversationOps.of(context) }
    val usageReader = remember {
        SandboxUsageReader(
            SandboxDirs(context),
            { com.shlok.ezer.chat.ConversationStore.shared(context).list(includeArchived = true).map { WorkspaceConversation(it.id, it.title, it.projectId) } },
            { com.shlok.ezer.task.TaskCenterState.of(context).activeConversations.value },
            { com.shlok.ezer.chat.ProjectStore.of(context).projects.value.map { WorkspaceProject(it.id, it.name) } },
            { id -> workspaceKeyOf(context, id) },
        )
    }
    var usage by remember { mutableStateOf<SandboxUsage?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) {
        usage = withContext(Dispatchers.IO) { runCatching { usageReader.read() }.getOrNull() }
    }
    val scope = rememberCoroutineScope()
    fun clearing(block: suspend () -> Unit) {
        scope.launch {
            runCatching { block() }
            reload++
        }
    }
    AdvancedSection(
        status = status, networkAllowed = network, isolationIssue = state.isolationIssue != null,
        plainTitle = conversations::plainTitle,
        onNetworkChange = {
            state.networkAllowed = it
            network = it
            if (it) RuntimePreparer.ensure(context, retryFailed = true)
        },
        usage = usage,
        onOpenTerminal = { w ->
            val pid = w.projectId
            val cid = w.conversationId
            if (pid != null) TerminalLauncher.openWorkspace(context, WorkspaceKey.Project(pid), w.title)
            else if (cid != null) TerminalLauncher.open(context, cid, w.title)
        },
        onClearWorkspace = { w -> clearing { usageReader.clear(w.dirName) } },
        onClearAll = { clearing { usageReader.clearAll() } },
        onReset = {
            scope.launch {
                RootfsInstaller.create(context).reset()
                RuntimePreparer.ensure(context, retryFailed = true)
                reload++
            }
        },
    )
}

@Composable
fun AdvancedSection(
    status: SandboxStatus,
    networkAllowed: Boolean,
    isolationIssue: Boolean,
    plainTitle: (String) -> String,
    onNetworkChange: (Boolean) -> Unit,
    onReset: () -> Unit,
    
    usage: SandboxUsage? = null,
    onOpenTerminal: (WorkspaceUsage) -> Unit = {},
    onClearWorkspace: (WorkspaceUsage) -> Unit = {},
    onClearAll: () -> Unit = {},
) {
    if (status is SandboxStatus.Unsupported) return
    var confirming by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf<WorkspaceUsage?>(null) }
    var clearingAll by remember { mutableStateOf(false) }

    GroupCard {
        ListRow(
            EzerIcons.Link, SandboxCopy.NETWORK_TITLE, SandboxCopy.NETWORK_SUBTITLE, first = true,
            modifier = Modifier.focusHighlightTarget(SettingsFocusKey.SANDBOX_NETWORK),
        ) {
            EzerSwitch(networkAllowed, onNetworkChange, Modifier.testTag("sandbox-network"))
        }
        if (isolationIssue) Note(SandboxCopy.ISOLATION_UNAVAILABLE, EzerTheme.colors.bad)
    }

    usage?.let { u -> UsageGroup(u, plainTitle, onClear = { clearing = it }, onClearAll = { clearingAll = true }) }

    GroupCard(Modifier.padding(top = 12.dp)) {
        ListRow(
            null, tr(R.string.sandbox_reset), SandboxCopy.resetSubtitle(status), first = true,
            titleColor = EzerTheme.colors.bad,
            onClick = if (status is SandboxStatus.Installing) null else ({ confirming = true }),
            modifier = Modifier.focusHighlightTarget(SettingsFocusKey.SANDBOX_RESET),
        )
    }

    clearing?.let { w ->
        EzerDialog(
            onDismissRequest = { clearing = null },
            title = { Text(SandboxCopy.workspaceTitle(w, plainTitle)) },
            text = { Text(if (w.busy) tr(R.string.sandbox_usage_busy) else SandboxCopy.clearBody(w, plainTitle)) },
            confirmButton = {
                Row {
                    if (w.conversationId != null || w.projectId != null) {
                        TextButton({ clearing = null; onOpenTerminal(w) }, Modifier.testTag("sandbox-workspace-terminal")) { Text(tr(R.string.terminal_open_action)) }
                    }
                    if (!w.busy) {
                        TextButton({ clearing = null; onClearWorkspace(w) }) { Text(SandboxCopy.CLEAR, color = EzerTheme.colors.bad) }
                    }
                }
            },
            dismissButton = { TextButton({ clearing = null }) { Text(tr(R.string.cancel)) } },
        )
    }
    if (clearingAll) {
        EzerDialog(
            onDismissRequest = { clearingAll = false },
            title = { Text(SandboxCopy.CLEAR_ALL_TITLE) },
            text = { Text(SandboxCopy.CLEAR_ALL_BODY) },
            confirmButton = { TextButton({ clearingAll = false; onClearAll() }) { Text(SandboxCopy.CLEAR, color = EzerTheme.colors.bad) } },
            dismissButton = { TextButton({ clearingAll = false }) { Text(tr(R.string.cancel)) } },
        )
    }

    if (confirming) {
        EzerDialog(
            onDismissRequest = { confirming = false },
            title = { Text(SandboxCopy.RESET_TITLE) },
            text = { Text(SandboxCopy.RESET_BODY) },
            confirmButton = { TextButton({ confirming = false; onReset() }) { Text(tr(R.string.reset), color = EzerTheme.colors.bad) } },
            dismissButton = { TextButton({ confirming = false }) { Text(tr(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Note(text: String, color: Color) {
    Text(text, Modifier.fillMaxWidth().padding(start = 60.dp, end = 16.dp, bottom = 10.dp), style = EzerType.Hint, color = color)
}

@Composable
private fun UsageGroup(
    u: SandboxUsage,
    plainTitle: (String) -> String,
    onClear: (WorkspaceUsage) -> Unit,
    onClearAll: () -> Unit,
) {
    val c = EzerTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        GroupLabel(SandboxCopy.USAGE_TITLE, Modifier.weight(1f))
        Text(SandboxCopy.total(u), style = EzerType.Label, color = c.ink3)
    }
    GroupCard {
        Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.SANDBOX_USAGE)) {
            SandboxCopy.usageRows(u).forEachIndexed { i, (name, bytes) ->
                ListRow(null, name, first = i == 0) { RowValue(SandboxCopy.size(bytes)) }
            }
        }
    }
    if (u.workspaces.isNotEmpty()) {
        GroupLabel(tr(R.string.sandbox_usage_workspaces))
        GroupCard {
            u.workspaces.forEachIndexed { i, w ->
                ListRow(
                    null, SandboxCopy.workspaceTitle(w, plainTitle), if (w.busy) tr(R.string.sandbox_usage_busy) else null, first = i == 0,
                    onClick = { onClear(w) },
                ) {
                    RowValue(SandboxCopy.size(w.bytes)); RowChevron()
                }
            }
            if (u.workspaces.any { !it.busy }) {
                ListRow(null, SandboxCopy.CLEAR_ALL, titleColor = c.bad, onClick = onClearAll)
            }
        }
    }
}
