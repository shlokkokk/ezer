package com.shlok.ezer.ui.terminal

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.shlok.ezer.feature.tools.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.cap.sandbox.SandboxState
import com.shlok.ezer.contracts.WorkspaceKey
import com.shlok.ezer.contracts.WorkspaceLookup
import com.shlok.ezer.core.workspace.SandboxError
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.task.TaskCenterState
import com.shlok.ezer.terminal.TerminalHub
import com.shlok.ezer.terminal.TerminalSession
import com.shlok.ezer.ui.components.BarIconButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.PageBackground
import com.shlok.ezer.ui.components.TopBar
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
internal fun TerminalRoute(
    conversationId: String?,
    workspaceKey: WorkspaceKey?,
    title: String?,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val terminals = remember(context) { TerminalHub.of(context) }
    val workspaceLookup = remember(context) { WorkspaceLookup.of(context) }
    val targetKey = workspaceKey ?: WorkspaceKey.parse(workspaceLookup.workspaceWireOf(requireNotNull(conversationId)))
    var attempt by remember { mutableIntStateOf(0) }
    var session by remember {
        mutableStateOf(
            (if (workspaceKey != null) terminals.sessionForWorkspace(workspaceKey)
            else terminals.session(requireNotNull(conversationId)))
                ?.takeIf { it.phase.value == TerminalSession.Phase.Running },
        )
    }
    var opening by remember { mutableStateOf(session == null) }
    var error by remember { mutableStateOf<SandboxError?>(null) }

    LaunchedEffect(conversationId, workspaceKey, attempt) {
        if (session != null) { opening = false; return@LaunchedEffect }
        opening = true
        error = null
        try {
            session = if (workspaceKey != null) terminals.openWorkspace(workspaceKey, title)
            else terminals.open(requireNotNull(conversationId), title)
        } catch (e: SandboxError) {
            error = e
        } catch (e: Exception) {
            error = SandboxError("terminal_failed", e.message ?: "terminal failed", recoverable = true)
        } finally {
            opening = false
        }
    }

    val closed = remember { MutableStateFlow(TerminalSession.Phase.Closed) }
    val noExit = remember { MutableStateFlow<Int?>(null) }
    val phase by (session?.phase ?: closed).collectAsStateWithLifecycle()
    val exitCode by (session?.exitCode ?: noExit).collectAsStateWithLifecycle()
    val network = session?.network ?: SandboxState.get(context).networkAllowed
    val running = TaskCenterState.of(context).activeConversations.collectAsStateWithLifecycle().value.any {
        WorkspaceKey.parse(workspaceLookup.workspaceWireOf(it)) == targetKey
    }

    TerminalScreen(
        session = session,
        conversationTitle = title,
        network = network,
        taskRunning = running,
        opening = opening,
        error = error,
        phase = phase,
        exitCode = exitCode,
        onRetry = {
            session?.let {
                if (workspaceKey != null) terminals.closeWorkspace(workspaceKey)
                else terminals.close(requireNotNull(conversationId))
            }
            session = null
            attempt++
        },
        onClose = {
            if (workspaceKey != null) terminals.closeWorkspace(workspaceKey)
            else terminals.close(requireNotNull(conversationId))
            onDone()
        },
        onBack = onDone,
    )
}

@Composable
private fun TerminalScreen(
    session: TerminalSession?,
    conversationTitle: String?,
    network: Boolean,
    taskRunning: Boolean,
    opening: Boolean,
    error: SandboxError?,
    phase: TerminalSession.Phase,
    exitCode: Int?,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    onBack: () -> Unit,
) {
    val c = EzerTheme.colors
    val context = LocalContext.current
    var confirmClose by remember { mutableStateOf(false) }
    var moreExpanded by remember(session) { mutableStateOf(false) }
    val finished = phase != TerminalSession.Phase.Running

    val modifierController = remember(session) { TerminalModifierController() }
    val modifiers by modifierController.state.collectAsStateWithLifecycle()
    var page by remember(session) { mutableIntStateOf(0) } // a new page when the last one broke; the program goes on, and its output is shown again
    val handle = remember(session, modifierController, page) {
        session?.let { createTerminalWebView(context, it, modifierController) { page++ } }
    }
    LaunchedEffect(session, finished) {
        if (finished) {
            modifierController.reset()
            moreExpanded = false
        }
    }
    DisposableEffect(handle, modifierController) {
        onDispose {
            modifierController.reset()
            (handle?.view?.parent as? ViewGroup)?.removeView(handle.view)
            handle?.close()
        }
    }

    BackHandler {
        if (finished) onBack() else confirmClose = true
    }

    fun send(bytes: ByteArray) {
        val s = session ?: return
        runCatching { s.writeBytes(bytes) }
        handle?.focus()
    }

    PageBackground {
        Column(Modifier.fillMaxSize().imePadding()) {
            TopBar(
                title = tr(R.string.terminal_title),
                left = EzerIcons.Back,
                onLeft = { if (finished) onBack() else confirmClose = true },
                leftLabel = stringResource(DesignR.string.back),
                subtitle = listOfNotNull(
                    conversationTitle?.takeIf { it.isNotBlank() },
                    tr(if (network) R.string.terminal_network_on else R.string.terminal_network_off),
                ).joinToString(" · "),
                right = {
                    BarIconButton(
                        EzerIcons.Keyboard,
                        tr(R.string.terminal_keyboard),
                        onClick = { handle?.showKeyboard() },
                        enabled = handle != null && !finished,
                        modifier = Modifier.testTag("terminal-keyboard"),
                        iconSize = 20.dp,
                    )
                    BarIconButton(
                        EzerIcons.Copy,
                        tr(R.string.terminal_copy_all),
                        onClick = { handle?.copyAll() },
                        enabled = handle != null,
                        modifier = Modifier.testTag("terminal-copy-all"),
                        iconSize = 20.dp,
                    )
                    BarIconButton(
                        EzerIcons.Close,
                        tr(R.string.terminal_close),
                        onClick = { if (finished) onBack() else confirmClose = true },
                        modifier = Modifier.testTag("terminal-close"),
                        iconSize = 20.dp,
                    )
                },
            )

            if (taskRunning) {
                Text(
                    tr(R.string.terminal_task_running),
                    Modifier.fillMaxWidth().background(c.warn.copy(alpha = 0.12f)).padding(horizontal = 16.dp, vertical = 8.dp),
                    style = EzerType.Hint,
                    color = c.warn,
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth().background(ConsoleBg)) {
                when {
                    opening -> Message(tr(R.string.terminal_preparing))
                    error != null -> ErrorBox(error, onRetry)
                    session == null -> Message(tr(R.string.terminal_unavailable))
                    else -> {
                        val h = handle
                        if (h != null) {
                            key(h) {
                                AndroidView(factory = { h.view }, modifier = Modifier.fillMaxSize())
                            }
                        } else {
                            Message(tr(R.string.terminal_unavailable))
                        }
                        if (finished) {
                            ResultBanner(phase, exitCode, onRetry, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
                        }
                    }
                }
            }

            if (!opening && error == null && session != null && !finished) {
                ExtraKeys(
                    modifiers = modifiers,
                    moreExpanded = moreExpanded,
                    onKey = { send(modifierController.encodeKey(it)) },
                    onChar = { send(modifierController.encodeChar(it)) },
                    onCombo = { send(modifierController.encodeCombo(it)) },
                    onTapCtrl = { modifierController.tapCtrl(); handle?.focus() },
                    onLongPressCtrl = { modifierController.longPressCtrl(); handle?.focus() },
                    onTapAlt = { modifierController.tapAlt(); handle?.focus() },
                    onLongPressAlt = { modifierController.longPressAlt(); handle?.focus() },
                    onToggleMore = { moreExpanded = !moreExpanded; handle?.focus() },
                )
            }
        }
    }

    if (confirmClose) {
        EzerDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text(tr(R.string.terminal_close_title)) },
            text = { Text(tr(R.string.terminal_close_body)) },
            confirmButton = {
                TextButton({ confirmClose = false; onClose() }) { Text(tr(R.string.terminal_close_confirm), color = c.bad) }
            },
            dismissButton = {
                TextButton({ confirmClose = false }) { Text(tr(DesignR.string.cancel)) }
            },
        )
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.TopStart) {
        Text(text, style = EzerType.Body, color = ConsoleDim)
    }
}

@Composable
private fun ErrorBox(error: SandboxError, onRetry: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text(errorText(error), style = EzerType.Body, color = ConsoleFg)
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onRetry) { Text(tr(R.string.terminal_retry), color = EzerTheme.colors.ink) }
    }
}

@Composable
private fun ResultBanner(phase: TerminalSession.Phase, exitCode: Int?, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    Row(
        modifier.fillMaxWidth().background(c.surface.copy(alpha = 0.96f)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(resultText(phase, exitCode), Modifier.weight(1f), style = EzerType.Body, color = c.ink)
        TextButton(onClick = onRetry) { Text(tr(R.string.terminal_retry), color = c.ink) }
    }
}

private fun resultText(phase: TerminalSession.Phase, exitCode: Int?): String = when (phase) {
    TerminalSession.Phase.Revoked -> tr(R.string.terminal_revoked)
    TerminalSession.Phase.Exited -> exitCode?.let { tr(R.string.terminal_exited, it) } ?: tr(R.string.terminal_closed)
    else -> tr(R.string.terminal_closed)
}

private fun errorText(error: SandboxError): String = when (error.code) {
    "sandbox_unsupported" -> tr(R.string.terminal_unsupported)
    "storage_low" -> tr(R.string.terminal_storage_low)
    "terminal_limit" -> tr(R.string.terminal_limit)
    "sandbox_busy" -> tr(R.string.terminal_busy)
    "sandbox_network_isolation_unavailable" -> tr(DesignR.string.sandbox_isolation_unavailable)
    else -> error.message ?: tr(R.string.terminal_unavailable)
}

private val ConsoleBg = Color(0xFF101210)
private val ConsoleFg = Color(0xFFE8E8DF)
private val ConsoleDim = Color(0xFF8A8F86)
