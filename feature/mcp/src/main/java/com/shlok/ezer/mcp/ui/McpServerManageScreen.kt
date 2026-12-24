package com.shlok.ezer.mcp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.settings.McpServerConfig
import com.shlok.ezer.settings.McpServerStore
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.KeyboardDismissArea
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.openInSystemBrowser
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.launch
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.mcp

@Composable
fun McpServerManageScreen(
    store: McpServerStore,
    connector: McpConnectorState,
    config: McpServerConfig,
    onEdit: () -> Unit,
    onDeleted: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val langTag = remember(context) { AppLanguage.resolved(context).tag ?: "en" }
    val logos = remember(context) { McpLogos.load(context) }
    val servers by store.servers.collectAsStateWithLifecycle()
    val savedTokenIds by store.savedTokenIds.collectAsStateWithLifecycle()
    val health by store.health.collectAsStateWithLifecycle()
    val current = servers.firstOrNull { it.id == config.id } ?: config
    val state = health[current.id]
    val scope = rememberCoroutineScope()
    val c = EzerTheme.colors

    var showTools by remember(current.id) { mutableStateOf(false) }
    var replacing by remember(current.id) { mutableStateOf(false) }
    var confirmingClearToken by remember(current.id) { mutableStateOf(false) }
    var confirmingDelete by remember(current.id) { mutableStateOf(false) }
    var testing by remember(current.id) { mutableStateOf(false) }
    var signingIn by remember(current.id) { mutableStateOf(false) }
    var actionFeedback by remember(current.id) { mutableStateOf<Pair<String, Boolean>?>(null) }

    val isPreset = current.presetSnapshot != null
    val isOAuth = current.auth == "oauth"
    val secretFields = current.presetSnapshot?.fields?.filter { it.secret }.orEmpty()
    val isCustomToken = !isPreset && current.transport != "stdio" && current.auth == "token"
    val hasCredentials = secretFields.isNotEmpty() || isCustomToken
    val hasSavedToken = isCustomToken && current.id in savedTokenIds
    val address = if (current.transport == "stdio") current.command else current.url
    val (icon, brandTile) = mcpServerIcon(current, logos)
    val savedLabel = S.mcp.modelsKeySaved
    val busy = testing || signingIn

    fun runTest() {
        if (busy) return
        testing = true
        actionFeedback = null
        scope.launch {
            try {
                val result = store.test(current)
                result.onFailure { err ->
                    if (store.health.value[current.id]?.ok != false) {
                        actionFeedback = (err.message ?: err.javaClass.simpleName) to true
                    }
                }
            } finally {
                testing = false
            }
        }
    }

    val statusTitle = when {
        testing -> S.mcp.serversTesting
        signingIn -> S.mcp.serversSigningIn
        state != null && !state.ok -> S.mcp.serversStatusFail(reason = state.message.orEmpty())
        !current.enabled -> S.design.stateOff
        state?.ok == true -> S.mcp.serversStatusOk(count = state.tools.size)
        else -> S.design.stateOn
    }
    val statusColor = if (!busy && state != null && !state.ok) c.bad else Color.Unspecified
    val statusTone = when {
        !busy && state != null && !state.ok -> TileTone.Bad
        !busy && current.enabled && state?.ok == true -> TileTone.Ok
        else -> TileTone.Neutral
    }

    PageScaffold(current.name, onBack, viewportModifier = Modifier.imePadding()) {
        GroupCard {
            ListRow(
                icon = icon,
                title = statusTitle,
                subtitle = address.takeIf { it.isNotBlank() },
                first = true,
                titleColor = statusColor,
                tone = statusTone,
                brandTile = brandTile,
            ) {
                EzerSwitch(current.enabled, { on -> store.setEnabled(current.id, on) })
            }
        }

        McpToolsFoldCard(
            expanded = showTools,
            onToggle = {
                val opening = !showTools
                showTools = opening
                if (opening && state == null && !busy) {
                    runTest()
                }
            },
            tools = if (state?.ok == true) state.tools else null,
            loading = testing,
            error = if (state != null && !state.ok) state.message.orEmpty() else actionFeedback?.takeIf { it.second }?.first,
            onRetry = ::runTest,
        )

        GroupCard {
            ListRow(
                EzerIcons.Refresh,
                S.mcp.manageTest,
                first = true,
                onClick = if (busy) null else ::runTest,
            ) {
                if (testing) RowValue(S.mcp.serversTesting) else RowChevron()
            }
            if (isOAuth) {
                ListRow(
                    EzerIcons.Key,
                    S.mcp.manageReauthorize,
                    onClick = if (busy) null else ({
                        signingIn = true
                        actionFeedback = null
                        scope.launch {
                            try {
                                val authResult = store.authorize(current) { link -> openInSystemBrowser(context, link) }
                                authResult.fold(
                                    onSuccess = {
                                        val testResult = store.test(current)
                                        testResult.onFailure { err ->
                                            if (store.health.value[current.id]?.ok != false) {
                                                actionFeedback = (err.message ?: err.javaClass.simpleName) to true
                                            }
                                        }
                                    },
                                    onFailure = { err ->
                                        actionFeedback = (err.message ?: err.javaClass.simpleName) to true
                                    },
                                )
                            } finally {
                                signingIn = false
                            }
                        }
                    }),
                ) {
                    if (signingIn) RowValue(S.mcp.serversSigningIn) else RowChevron()
                }
            }
            if (hasCredentials) {
                ListRow(
                    EzerIcons.Key,
                    S.mcp.manageReplace,
                    onClick = if (busy) null else ({ replacing = true }),
                ) { RowChevron() }
            }
            if (!isPreset) {
                ListRow(
                    EzerIcons.Edit,
                    S.mcp.manageEdit,
                    onClick = if (busy) null else onEdit,
                ) { RowChevron() }
            }
        }

        actionFeedback?.let { (text, isError) ->
            FooterNote(text, color = if (isError) c.bad else c.ok)
        }

        GroupCard {
            if (hasSavedToken) {
                ListRow(
                    EzerIcons.Close,
                    S.mcp.manageClearToken,
                    titleColor = c.bad,
                    tone = TileTone.Bad,
                    first = true,
                    onClick = if (busy) null else ({ confirmingClearToken = true }),
                    modifier = Modifier.testTag("mcp-manage-clear-token"),
                )
            }
            ListRow(
                EzerIcons.Trash,
                S.mcp.serversDelete,
                titleColor = c.bad,
                tone = TileTone.Bad,
                first = !hasSavedToken,
                onClick = { confirmingDelete = true },
            )
        }
    }

    if (replacing && hasCredentials) {
        var secretValues by remember(current.id) { mutableStateOf(secretFields.associate { it.id to "" }) }
        var token by remember(current.id) { mutableStateOf("") }
        val hasInput = mcpReplaceCredentialCanSave(secretFields.size, secretValues, token)
        EzerDialog(
            onDismissRequest = { replacing = false },
            title = { Text(S.mcp.manageReplace) },
            text = {
                KeyboardDismissArea {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (secretFields.isNotEmpty()) {
                            secretFields.forEach { field ->
                                McpFieldBox(
                                    label = field.label.resolve(langTag),
                                    value = secretValues[field.id].orEmpty(),
                                    onValueChange = { v -> secretValues = secretValues + (field.id to v) },
                                    containerModifier = Modifier.fillMaxWidth(),
                                    placeholder = field.help?.resolve(langTag),
                                    secret = true,
                                )
                            }
                        } else {
                            McpFieldBox(
                                label = S.mcp.token,
                                value = token,
                                onValueChange = { token = it },
                                containerModifier = Modifier.fillMaxWidth(),
                                secret = true,
                            )
                        }
                        Text(
                            mcpReplaceCredentialHint(secretFields.size),
                            style = EzerType.Hint,
                            color = c.ink3,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (secretFields.isNotEmpty()) {
                            connector.replaceSecrets(current, secretValues)
                        } else if (token.isNotBlank()) {
                            store.setToken(current.id, token)
                        }
                        showTools = false
                        replacing = false
                        actionFeedback = savedLabel to false
                    },
                    enabled = hasInput,
                ) {
                    Text(S.mcp.serversSave)
                }
            },
            dismissButton = {
                TextButton({ replacing = false }) { Text(S.design.cancel) }
            },
        )
    }

    if (confirmingClearToken && hasSavedToken) {
        EzerDialog(
            onDismissRequest = { confirmingClearToken = false },
            title = { Text(S.mcp.clearTokenTitle) },
            text = { Text(S.mcp.clearTokenBody) },
            confirmButton = {
                TextButton(
                    onClick = {
                        store.clearToken(current.id)
                        replacing = false
                        showTools = false
                        actionFeedback = null
                        confirmingClearToken = false
                    },
                    modifier = Modifier.testTag("mcp-clear-token-confirm"),
                ) { Text(S.design.clear, color = c.bad) }
            },
            dismissButton = {
                TextButton({ confirmingClearToken = false }) { Text(S.design.cancel) }
            },
        )
    }

    if (confirmingDelete) {
        McpDeleteDialog(
            serverName = current.name,
            onConfirm = {
                store.remove(current.id)
                confirmingDelete = false
                onDeleted()
            },
            onDismiss = { confirmingDelete = false },
        )
    }
}

internal fun mcpReplaceCredentialHint(secretFieldCount: Int): String =
    if (secretFieldCount > 1) S.mcp.manageReplaceHint else S.mcp.manageReplaceSingleHint

internal fun mcpReplaceCredentialCanSave(
    secretFieldCount: Int,
    secretValues: Map<String, String>,
    token: String,
): Boolean = if (secretFieldCount > 0) {
    secretValues.values.any { it.isNotBlank() }
} else {
    token.isNotBlank()
}
