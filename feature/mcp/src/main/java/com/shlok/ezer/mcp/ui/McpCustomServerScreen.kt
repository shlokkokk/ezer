package com.shlok.ezer.mcp.ui

import com.shlok.ezer.ui.components.rememberLeave
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.shlok.ezer.settings.McpServerConfig
import com.shlok.ezer.settings.McpServerStore
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.FoldRow
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.KeyboardDismissArea
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PageBackground
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.TopBar
import com.shlok.ezer.ui.openInSystemBrowser
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerSpace
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.launch
import java.util.UUID
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.mcp

@Composable
fun McpCustomServerScreen(
    store: McpServerStore,
    initial: McpServerConfig?,
    onSaved: () -> Unit,
    onBack: () -> Unit,
    onDeleted: (() -> Unit)? = null,
) {
    val key = initial?.id
    var name by remember(key) { mutableStateOf(initial?.name.orEmpty()) }
    var url by remember(key) { mutableStateOf(initial?.url.orEmpty()) }
    var token by remember(key) { mutableStateOf("") }
    var allowLocal by remember(key) { mutableStateOf(initial?.allowLocalHttp == true) }
    var trustAnnotations by remember(key) { mutableStateOf(initial?.trust == "trust-annotations") }
    var oauth by remember(key) { mutableStateOf(initial?.auth == "oauth") }
    var transport by remember(key) { mutableStateOf(initial?.transport ?: "streamable-http") }
    var command by remember(key) { mutableStateOf(initial?.command.orEmpty()) }
    var allowlist by remember(key) { mutableStateOf(initial?.allowedTools?.joinToString(", ").orEmpty()) }
    var headers by remember(key) { mutableStateOf(initial?.headers?.map { it.key to it.value }.orEmpty()) }
    var advanced by remember(key) { mutableStateOf(false) }
    var timeout by remember(key) { mutableStateOf((initial?.timeoutSec ?: 60).toString()) }
    var preview by remember(key) { mutableStateOf((initial?.previewChars ?: 4000).toString()) }
    var budget by remember(key) { mutableStateOf(initial?.maxCostUnits?.toString().orEmpty()) }
    var feedback by remember(key) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var testing by remember(key) { mutableStateOf(false) }
    var signingIn by remember(key) { mutableStateOf(false) }
    var confirmingDelete by remember(key) { mutableStateOf(false) }
    var savedId by remember(key) { mutableStateOf(initial?.id) }
    val savedTokenIds by store.savedTokenIds.collectAsStateWithLifecycle()
    val hasSavedToken = savedId != null && savedId in savedTokenIds
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val c = EzerTheme.colors
    val signInLabel = S.mcp.serversSignIn
    val signInOk = S.mcp.serversSignInOk
    val transportIds = listOf("streamable-http", "http-sse", "stdio")
    val transportLabels = listOf(
        S.mcp.serversTransportHttp,
        S.mcp.serversTransportSse,
        S.mcp.serversTransportStdio,
    )
    val busy = testing || signingIn

    fun config(): McpServerConfig {
        val id = savedId ?: initial?.id ?: UUID.randomUUID().toString()
        val enabled = store.servers.value.firstOrNull { it.id == id }?.enabled ?: initial?.enabled ?: true
        val parsedTimeout = if (timeout.isBlank()) 60 else (timeout.toIntOrNull() ?: 0)
        val parsedPreview = if (preview.isBlank()) 4000 else (preview.toIntOrNull() ?: 0)
        return McpServerConfig(
            id = id,
            name = name.trim(),
            url = if (transport == "stdio") "" else url.trim(),
            enabled = enabled,
            trust = if (trustAnnotations) "trust-annotations" else "restricted",
            timeoutSec = parsedTimeout,
            previewChars = parsedPreview,
            maxCostUnits = budget.trim().toLongOrNull(),
            allowLocalHttp = allowLocal,
            transport = transport,
            command = if (transport == "stdio") command.trim() else "",
            auth = if (oauth && transport != "stdio") "oauth" else "token",
            allowedTools = allowlist.split(',').map { it.trim() }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() },
            headers = headers.filter { it.first.isNotBlank() && it.second.isNotBlank() }
                .associate { it.first.trim() to it.second.trim() },
        )
    }

    var kept by remember(key) { mutableStateOf(config().copy(id = "")) }

    fun save(): McpServerConfig? {
        val cfg = config()
        val result = if (savedId == null) {
            val initialToken = token.takeIf { it.isNotBlank() && cfg.transport != "stdio" && cfg.auth != "oauth" }
            store.add(cfg, initialToken).onSuccess {
                savedId = it.id
            }
        } else {
            store.update(cfg).also {
                if (it.isSuccess) {
                    when {
                        cfg.transport == "stdio" -> {
                            store.clearToken(cfg.id)
                            store.clearOAuth(cfg.id)
                        }
                        cfg.auth == "oauth" -> {
                            store.clearToken(cfg.id)
                        }
                        else -> {
                            store.clearOAuth(cfg.id)
                            if (token.isNotBlank()) {
                                store.setToken(cfg.id, token)
                            }
                        }
                    }
                }
            }
        }
        result.exceptionOrNull()?.let { err ->
            feedback = (err.message ?: err.javaClass.simpleName) to true
            return null
        }
        feedback = null
        kept = cfg.copy(id = "")
        token = ""
        return cfg
    }
    val leave = rememberLeave(!busy && (token.isNotBlank() || config().copy(id = "") != kept), back = true, onLeave = onBack)

    KeyboardDismissArea {
        PageBackground {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).imePadding()) {
                TopBar(
                    if (initial == null) S.mcp.catalogCustomServer else name.ifBlank { initial.name },
                    EzerIcons.Back,
                    leave,
                    S.design.back,
                )
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = EzerTheme.rowInset),
                ) {
                    Spacer(Modifier.height(EzerSpace.S4))
                    GroupCard(note = if (transport == "stdio") S.mcp.serversStdioHelp else null) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            McpFieldBox(
                                label = S.mcp.serversName,
                                value = name,
                                onValueChange = { name = it; feedback = null },
                                containerModifier = Modifier.fillMaxWidth(),
                                enabled = !busy,
                            )
                            SegmentedControl(
                                options = transportLabels,
                                selected = transportIds.indexOf(transport).coerceAtLeast(0),
                                onSelect = {
                                    transport = transportIds[it]
                                    feedback = null
                                },
                            )
                            if (transport == "stdio") {
                                McpFieldBox(
                                    label = S.mcp.serversCommand,
                                    value = command,
                                    onValueChange = { command = it; feedback = null },
                                    containerModifier = Modifier.fillMaxWidth(),
                                    enabled = !busy,
                                )
                            } else {
                                McpFieldBox(
                                    label = S.mcp.serversUrl,
                                    value = url,
                                    onValueChange = { url = it; feedback = null },
                                    containerModifier = Modifier.fillMaxWidth(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                    enabled = !busy,
                                )
                                if (!oauth) {
                                    McpFieldBox(
                                        label = S.mcp.serversToken,
                                        value = token,
                                        onValueChange = { token = it; feedback = null },
                                        containerModifier = Modifier.fillMaxWidth(),
                                        placeholder = if (hasSavedToken) S.mcp.manageReplaceHint else null,
                                        secret = true,
                                        enabled = !busy,
                                    )
                                }
                            }
                        }
                        if (transport != "stdio") {
                            ListRow(
                                null,
                                S.mcp.serversUseOauth,
                            ) {
                                EzerSwitch(oauth, { oauth = it; feedback = null }, enabled = !busy)
                            }
                            ListRow(
                                null,
                                S.mcp.serversAllowLocalHttp,
                            ) {
                                EzerSwitch(allowLocal, { allowLocal = it; feedback = null }, enabled = !busy)
                            }
                        }
                    }

                    if (oauth && transport != "stdio") {
                        val resources = androidx.compose.ui.platform.LocalResources.current
                        EzerButton(
                            text = if (signingIn) S.mcp.serversSigningIn else signInLabel,
                            onClick = {
                                val saved = save() ?: return@EzerButton
                                signingIn = true
                                scope.launch {
                                    try {
                                        val result = store.authorize(saved) { link -> openInSystemBrowser(context, link) }
                                        result.fold(
                                            onSuccess = { feedback = signInOk to false },
                                            onFailure = { err ->
                                                feedback = S.mcp.serversSignInFailed(reason = err.message ?: err.javaClass.simpleName) to true
                                            },
                                        )
                                    } finally {
                                        signingIn = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Medium,
                            enabled = !busy,
                        )
                    }

                    GroupLabel(S.mcp.customHeaders)
                    GroupCard {
                        headers.forEachIndexed { i, (hname, hvalue) ->
                            if (i > 0) Hairline(start = 16.dp)
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    McpFieldBox(
                                        label = S.mcp.customHeaderName,
                                        value = hname,
                                        onValueChange = { v ->
                                            headers = headers.toMutableList().also { it[i] = it[i].copy(first = v) }
                                            feedback = null
                                        },
                                        containerModifier = Modifier.weight(1f),
                                        enabled = !busy,
                                    )
                                    Box(
                                        Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .clickable(
                                                enabled = !busy,
                                                role = Role.Button,
                                                onClickLabel = S.mcp.serversDelete,
                                            ) {
                                                headers = headers.filterIndexed { idx, _ -> idx != i }
                                                feedback = null
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            EzerIcons.Trash,
                                            contentDescription = S.mcp.serversDelete,
                                            modifier = Modifier.size(18.dp),
                                            tint = c.bad,
                                        )
                                    }
                                }
                                McpFieldBox(
                                    label = S.mcp.customHeaderValue,
                                    value = hvalue,
                                    onValueChange = { v ->
                                        headers = headers.toMutableList().also { it[i] = it[i].copy(second = v) }
                                        feedback = null
                                    },
                                    containerModifier = Modifier.fillMaxWidth(),
                                    enabled = !busy,
                                )
                            }
                        }
                        ListRow(
                            EzerIcons.Plus,
                            S.mcp.customAddHeader,
                            first = headers.isEmpty(),
                            titleColor = c.ink,
                            onClick = if (busy) null else ({
                                headers = headers + ("" to "")
                                feedback = null
                            }),
                        )
                    }

                    GroupCard {
                        McpFieldBox(
                            label = S.mcp.serversAllowlist,
                            value = allowlist,
                            onValueChange = { allowlist = it; feedback = null },
                            containerModifier = Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 14.dp),
                            enabled = !busy,
                        )
                        ListRow(
                            null,
                            S.mcp.serversTrustAnnotations,
                        ) {
                            EzerSwitch(trustAnnotations, { trustAnnotations = it; feedback = null }, enabled = !busy)
                        }
                    }

                    GroupCard {
                        FoldRow(
                            title = S.mcp.customAdvanced,
                            expanded = advanced,
                            onToggle = { advanced = !advanced },
                            icon = EzerIcons.Gear,
                            first = true,
                        ) {
                            Hairline(start = 0.dp)
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                McpFieldBox(
                                    label = S.mcp.customTimeout,
                                    value = timeout,
                                    onValueChange = { timeout = it.filter(Char::isDigit).take(4); feedback = null },
                                    containerModifier = Modifier.fillMaxWidth(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    enabled = !busy,
                                )
                                McpFieldBox(
                                    label = S.mcp.customPreview,
                                    value = preview,
                                    onValueChange = { preview = it.filter(Char::isDigit).take(6); feedback = null },
                                    containerModifier = Modifier.fillMaxWidth(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    enabled = !busy,
                                )
                                McpFieldBox(
                                    label = S.mcp.customBudget,
                                    value = budget,
                                    onValueChange = { budget = it.filter(Char::isDigit).take(9); feedback = null },
                                    containerModifier = Modifier.fillMaxWidth(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    enabled = !busy,
                                )
                            }
                        }
                    }

                    if (initial != null && onDeleted != null) {
                        GroupCard {
                            ListRow(
                                EzerIcons.Trash,
                                S.mcp.serversDelete,
                                titleColor = c.bad,
                                tone = TileTone.Bad,
                                first = true,
                                onClick = if (busy) null else ({ confirmingDelete = true }),
                            )
                        }
                    }
                    Spacer(Modifier.height(EzerSpace.S12))
                }

                Column(Modifier.fillMaxWidth().background(c.bg)) {
                    Hairline(start = 0.dp)
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        feedback?.let { (text, isError) ->
                            Text(
                                text,
                                style = EzerType.Caption,
                                color = if (isError) c.bad else c.ok,
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            val resources = androidx.compose.ui.platform.LocalResources.current
                        EzerButton(
                                text = (if (testing) S.mcp.serversTesting else S.mcp.serversSaveTest),
                                onClick = {
                                    val saved = save() ?: return@EzerButton
                                    testing = true
                                    scope.launch {
                                        try {
                                            val result = store.test(saved)
                                            result.fold(
                                                onSuccess = {
                                                    val okSummary = S.mcp.serversStatusOk(count = it.tools.size)
                                                    val label = it.serverName?.takeIf { n -> n.isNotBlank() }
                                                        ?.let { n -> "$n · $okSummary" } ?: okSummary
                                                    feedback = label to false
                                                },
                                                onFailure = { err ->
                                                    feedback = (err.message ?: err.javaClass.simpleName) to true
                                                },
                                            )
                                        } finally {
                                            testing = false
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                kind = ButtonKind.Secondary,
                                size = ButtonSize.Medium,
                                enabled = !busy,
                            )
                            EzerButton(
                                text = S.mcp.serversSave,
                                onClick = {
                                    if (save() != null) onSaved()
                                },
                                modifier = Modifier.weight(1f),
                                size = ButtonSize.Medium,
                                enabled = !busy,
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmingDelete && initial != null && onDeleted != null) {
        McpDeleteDialog(
            serverName = name.ifBlank { initial.name },
            onConfirm = {
                store.remove(initial.id)
                confirmingDelete = false
                onDeleted()
            },
            onDismiss = { confirmingDelete = false },
        )
    }
}
