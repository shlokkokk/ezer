package com.shlok.ezer.mcp.ui

import com.shlok.ezer.ui.components.rememberPageStates
import com.shlok.ezer.ui.components.NavSlide
import com.shlok.ezer.ui.components.PageBack
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.engine.remote.TailscaleNode
import com.shlok.ezer.core.engine.remote.TokenClients
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.mcp.McpRuntime
import com.shlok.ezer.mcp.McpServerState
import com.shlok.ezer.settings.McpSettings
import com.shlok.ezer.settings.TailscaleSettings
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RadioRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.mcp

@Composable
fun McpScreen(runtime: McpRuntime, onBack: () -> Unit, onOpenConversation: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val conversationStore = remember { com.shlok.ezer.chat.ConversationStore.shared(context) }
    var conversations by remember { mutableStateOf<List<com.shlok.ezer.chat.ConversationSummary>>(emptyList()) }
    LaunchedEffect(Unit) {
        while (true) {
            conversations = withContext(Dispatchers.IO) {
                runCatching { externalConversations(conversationStore.list(includeArchived = true)) }.getOrDefault(conversations)
            }
            delay(2_000)
        }
    }
    val enabled by runtime.settings.enabled.collectAsStateWithLifecycle()
    val usbOn by runtime.usb.enabled.collectAsStateWithLifecycle()
    val relayConfig by runtime.relaySettings.config.collectAsStateWithLifecycle()
    val relayState by runtime.relayState.collectAsStateWithLifecycle()
    val tailscaleConfig by runtime.tailscaleSettings.config.collectAsStateWithLifecycle()
    val tailscaleState by (runtime.tailscale?.state ?: MutableStateFlow(TailscaleNode.State.Off)).collectAsStateWithLifecycle()
    val code by runtime.oauth.code.collectAsStateWithLifecycle()
    val clients by runtime.oauth.clients.collectAsStateWithLifecycle()
    val tokenClients by runtime.tokenClients.clients.collectAsStateWithLifecycle()
    val tailscaleMode = remember(tailscaleConfig, relayConfig) { runtime.remoteMode == TailscaleSettings.TAILSCALE && runtime.tailscale != null }
    val remoteOn = remember(tailscaleConfig, relayConfig) { runtime.remoteOn }
    val state by runtime.state.collectAsStateWithLifecycle()
    var addresses by remember { mutableStateOf<List<String>>(emptyList()) }
    var token by remember { mutableStateOf(runtime.tokenClients.newToken()) }
    fun issue(source: String) { val t = token; token = runtime.tokenClients.newToken(); scope.launch(Dispatchers.IO) { runtime.issueToken(t, source) } }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var editingPort by remember { mutableStateOf(false) }
    var openLogin by rememberSaveable { mutableStateOf(false) }
    var stack by rememberSaveable { mutableStateOf(listOf(ConnectPage.Home.name)) }
    fun go(p: ConnectPage) { stack = stack + p.name }
    fun back() { if (stack.size > 1) stack = stack.dropLast(1) else onBack() }
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    fun change(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { withContext(Dispatchers.IO) { action() } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { EzerLog.w("ConnectAi", "change failed", e) }
            finally { busy = false }
        }
    }
    LaunchedEffect(enabled, usbOn, remoteOn, relayConfig.paired) {
        if (!enabled) { addresses = emptyList(); return@LaunchedEffect }
        while (true) {
            addresses = withContext(Dispatchers.IO) { McpRuntime.addresses() }
            delay(2_000)
        }
    }
    LaunchedEffect(openLogin, tailscaleState) {
        val s = tailscaleState
        if (openLogin && s is TailscaleNode.State.Login) { openLogin = false; open(s.url) }
        else if (openLogin && (s is TailscaleNode.State.Funnel || s is TailscaleNode.State.Ready)) openLogin = false
    }
    val publicBase = remember(tailscaleState, relayState, relayConfig, tailscaleConfig) { if (remoteOn) runtime.publicBase() else null }
    val ui0 = ConnectAiUi(state, usbOn, enabled, (state as? McpServerState.Listening)?.port ?: runtime.settings.port, addresses, token,
        tailscaleMode = tailscaleMode, tailscaleOn = tailscaleConfig.on, tailscale = tailscaleState,
        relayPaired = relayConfig.paired, relayEnabled = relayConfig.enabled, relayState = relayState,
        publicBase = publicBase, clients = clients, tokenClients = tokenClients, code = code, conversations = conversations.size,
        conversationList = conversations, selected = selected)
    val t = token
    val hint = when {
        ui0.remoteReady && publicBase != null -> " " + S.mcp.cliRemoteHint(publicBase = publicBase, command = t)
        else -> " " + S.mcp.cliTokenHint(token = t)
    }
    val prompt = S.mcp.cliInstallPrompt + hint
    val ui = ui0.copy(prompt = prompt)
    val actions = ConnectActions(
        go = ::go, home = { stack = listOf(ConnectPage.Home.name) }, copy = { copy(context, it) }, openUrl = { open(it) },
        startTailscale = { openLogin = true; change { runtime.setTailscaleEnabled(true) } },
        cancelTailscale = { openLogin = false; change { runtime.setTailscaleEnabled(false) } },
        logoutTailscale = { change { runtime.logoutTailscale() }; stack = listOf(ConnectPage.Home.name) },
        usb = runtime::setUsbEnabled, wifi = runtime::setEnabled, fixPort = { editingPort = true },
        copyConfig = { ui.configUrl?.let { url -> copy(context, McpRuntime.clientConfig(url, token)); issue(TokenClients.FROM_CONFIG) } },
        issue = ::issue,
        newCode = runtime.oauth::newCode,
        openAi = { key -> selected = key; go(ConnectPage.Ai) },
        removeAi = { key ->
            change {
                if (key.startsWith("oauth:")) runtime.oauth.remove(key.removePrefix("oauth:"))
                else runtime.removeTokenClient(key.removePrefix("token:"))
            }
            back()
        },
        openConversation = onOpenConversation,
        openDocs = {
            val doc = "cli.md"
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DOCS_BASE + doc)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        },
    )
    NavSlide(
        stack, depth = { it.size }, states = rememberPageStates(), pageKey = { it.last() },
        back = if (stack.size > 1) PageBack(stack.dropLast(1), ::back) else null,
    ) { pages ->
        when (val shown = ConnectPage.valueOf(pages.last())) {
            ConnectPage.Conversations -> ExternalConversationsScreen(conversations, onOpenConversation, onBack = ::back)
            else -> ConnectAiPage(shown, ui, actions, busy, onBack = ::back, gateway = { GatewayPage(runtime) { copy(context, it) } })
        }
    }
    if (editingPort) PortDialog(current = ui.port, onPick = { runtime.setPort(it); editingPort = false }, onDismiss = { editingPort = false })
}

@Composable
internal fun ConnectAiPage(page: ConnectPage, ui: ConnectAiUi, actions: ConnectActions, busy: Boolean = false,
    onBack: () -> Unit, gateway: @Composable () -> Unit = {}) {
    val title = if (page == ConnectPage.Ai) ui.selectedAi?.let { aiLabel(it) }.orEmpty() else page.title()
    PageScaffold(title, onBack) {
        when (page) {
            ConnectPage.Home -> ConnectHome(ui, actions, busy)
            ConnectPage.Remote -> ConnectRemote(ui, actions, busy)
            ConnectPage.Ai -> ConnectAiDetail(ui, actions)
            ConnectPage.Add -> ConnectAdd(ui, actions)
            ConnectPage.Other -> ConnectOther(ui, actions)
            ConnectPage.Gateway -> gateway()
            ConnectPage.Cli -> ConnectCli(ui, actions)
            ConnectPage.Conversations -> Unit
        }
    }
}

@Composable
private fun PortDialog(current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    var custom by remember { mutableStateOf(if (current != McpSettings.DEFAULT_PORT) current.toString() else "") }
    val value = custom.toIntOrNull()?.takeIf { it in McpSettings.PORT_RANGE }
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.mcp.portTitle) },
        text = {
            Column {
                Text(S.mcp.portDialogSub, Modifier.padding(bottom = 8.dp))
                RadioRow(S.mcp.portDefault(port = McpSettings.DEFAULT_PORT.toString()), selected = current == McpSettings.DEFAULT_PORT,
                    onClick = { onPick(McpSettings.DEFAULT_PORT) }, first = true)
                EzerTextField(
                    value = custom,
                    onValueChange = { custom = it.filter(Char::isDigit).take(5) },
                    singleLine = true,
                    label = { Text(S.mcp.portCustom) },
                    isError = custom.isNotEmpty() && value == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                if (custom.isNotEmpty() && value == null) {
                    Text(S.mcp.portInvalid, Modifier.padding(top = 4.dp))
                }
            }
        },
        confirmButton = {
            TextButton({ value?.let(onPick) }, enabled = value != null) { Text(S.mcp.portApply) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S.design.cancel) } },
    )
}

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Ezer", text))
    context.showNotice(S.mcp.copied)
}

private const val DOCS_BASE = "https://github.com/shlokkokk/Ezer/blob/main/docs/"
