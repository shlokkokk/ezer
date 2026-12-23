package com.shlok.ezer.mcp.ui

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.mcp.R
import com.shlok.ezer.design.R as DesignR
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
        loading -> stringResource(R.string.mcp_servers_testing)
        error == null && tools != null -> tools.size.toString()
        else -> null
    }
    val trailingTone = if (!loading && error == null && tools != null) ValueTone.Ok else ValueTone.Plain

    GroupCard {
        FoldRow(
            title = stringResource(R.string.mcp_connect_view_tools),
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
                    stringResource(R.string.mcp_servers_testing),
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    style = EzerType.Caption,
                    color = c.ink3,
                )
                error != null -> {
                    Text(
                        stringResource(R.string.mcp_servers_status_fail, error),
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        style = EzerType.Caption,
                        color = c.bad,
                    )
                    if (onRetry != null) {
                        ListRow(
                            EzerIcons.Refresh,
                            stringResource(R.string.mcp_connect_retry),
                            titleColor = c.ink,
                            onClick = onRetry,
                        )
                    }
                }
                tools.isNullOrEmpty() -> Text(
                    stringResource(R.string.mcp_connect_success_tools, 0),
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    style = EzerType.Caption,
                    color = c.ink3,
                )
                else -> tools.forEachIndexed { i, tool ->
                    if (i > 0) Hairline(start = 16.dp)
                    Text(
                        tool,
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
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
        title = { Text(serverName) },
        text = { Text(stringResource(R.string.mcp_manage_delete_note)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.mcp_servers_delete), color = EzerTheme.colors.bad)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(DesignR.string.cancel))
            }
        },
    )
}
