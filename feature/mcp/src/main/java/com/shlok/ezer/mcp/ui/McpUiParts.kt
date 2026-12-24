package com.shlok.ezer.mcp.ui

import com.shlok.ezer.ui.components.named
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.shlok.ezer.settings.McpServerConfig
import com.shlok.ezer.ui.components.FoldRow
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.mcp

internal fun mcpServerIcon(server: McpServerConfig, logos: McpLogos): Pair<ImageVector, Color?> {
    val icon = server.presetId?.let { logos.logo(it) }
        ?: if (server.transport == "stdio") EzerIcons.Terminal else EzerIcons.Link
    return icon to server.presetId?.let { logos.tile(it) }
}

@Composable
internal fun McpFieldBox(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    containerModifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    placeholder: String? = null,
    secret: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    isError: Boolean = false,
    enabled: Boolean = true,
) {
    Box(containerModifier) {
        EzerTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.keepsKeyboard().then(fieldModifier),
            enabled = enabled,
            label = { Text(label) },
            placeholder = placeholder?.takeIf { it.isNotEmpty() }?.let { { Text(it) } },
            isError = isError,
            keyboardOptions = keyboardOptions,
            singleLine = true,
            secret = secret,
        )
    }
}

@Composable
internal fun McpToolsFoldCard(
    expanded: Boolean,
    onToggle: () -> Unit,
    tools: List<String>?,
    loading: Boolean = false,
    error: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    val c = EzerTheme.colors
    val trailingText = when {
        loading -> S.mcp.serversTesting
        error == null && tools != null -> tools.size.toString()
        else -> null
    }
    val trailingTone = if (!loading && error == null && tools != null) ValueTone.Ok else ValueTone.Plain

    GroupCard {
        FoldRow(
            title = S.mcp.connectViewTools,
            expanded = expanded,
            onToggle = onToggle,
            icon = EzerIcons.ListChecks,
            trailingText = trailingText,
            trailingTone = trailingTone,
            first = true,
        ) {
            Hairline(start = 0.dp)
            when {
                loading -> Text(
                    S.mcp.serversTesting,
                    Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 12.dp),
                    style = EzerType.Caption,
                    color = c.ink3,
                )
                error != null -> {
                    Text(
                        S.mcp.serversStatusFail(reason = error),
                        Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 10.dp),
                        style = EzerType.Caption,
                        color = c.bad,
                    )
                    if (onRetry != null) {
                        ListRow(
                            EzerIcons.Refresh,
                            S.mcp.connectRetry,
                            titleColor = c.ink,
                            onClick = onRetry,
                        )
                    }
                }
                tools.isNullOrEmpty() -> Text(
                    S.mcp.connectSuccessTools(count = 0),
                    Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 12.dp),
                    style = EzerType.Caption,
                    color = c.ink3,
                )
                else -> tools.forEachIndexed { i, tool ->
                    if (i > 0) Hairline(start = 16.dp)
                    Text(
                        tool,
                        Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 10.dp),
                        style = EzerType.Body,
                        fontFamily = FontFamily.Monospace,
                        color = c.ink,
                    )
                }
            }
        }
    }
}

@Composable
internal fun McpDeleteDialog(
    serverName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.mcp.manageDeleteTitle(server = serverName.named())) },
        text = { Text(S.mcp.manageDeleteNote) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(S.mcp.serversDelete, color = EzerTheme.colors.bad)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(S.design.cancel)
            }
        },
    )
}
