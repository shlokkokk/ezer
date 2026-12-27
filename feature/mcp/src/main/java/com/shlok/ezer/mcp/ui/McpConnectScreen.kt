package com.shlok.ezer.mcp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.engine.mcpclient.McpPreset
import com.shlok.ezer.core.engine.mcpclient.McpPresetField
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.settings.McpServerConfig
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.KeyboardDismissArea
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.openInBrowser
import com.shlok.ezer.ui.openInSystemBrowser
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.mcp

@Composable
fun McpConnectScreen(
    connector: McpConnectorState,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    val stage by connector.stage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val langTag = remember(context) { AppLanguage.resolvedTag(context) ?: "en" }
    val logos = remember(context) { McpLogos.load(context) }

    when (val s = stage) {
        McpConnectStage.Browsing -> Unit
        is McpConnectStage.Form -> ConnectForm(s.preset, s, langTag, logos, connector, onBack)
        is McpConnectStage.Connected -> ConnectSuccess(s.config, s.tools, logos, onDone, onBack)
    }
}

@Composable
private fun ConnectForm(
    preset: McpPreset,
    form: McpConnectStage.Form,
    langTag: String,
    logos: McpLogos,
    connector: McpConnectorState,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val c = EzerTheme.colors
    val category = McpCategory.of(preset)
    val authLabel = (when {
            preset.transport == "stdio" -> S.mcp.connectAuthStdio
            preset.auth == "oauth" -> S.mcp.connectAuthOauth
            preset.auth == "fields" -> S.mcp.connectAuthFields
            else -> S.mcp.connectAuthNone
        })
    val spec = preset.packageSpec
    val needsConsent = form.needsPackageConsent && spec != null
    val connecting = form.connecting

    fun value(field: McpPresetField): String =
        if (field.secret) form.secretValues[field.id].orEmpty() else form.values[field.id].orEmpty()

    KeyboardDismissArea {
        PageScaffold(preset.name, onBack, viewportModifier = Modifier.imePadding()) {
            GroupCard {
                ListRow(
                    logos.logo(preset.id) ?: McpCategory.icon(category),
                    authLabel,
                    subtitle = preset.summary.resolve(langTag),
                    first = true,
                    brandTile = logos.tile(preset.id),
                )
            }
            PresetDetails(preset, authLabel)
            if (preset.fields.isNotEmpty()) {
                GroupCard {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        preset.fields.forEach { field ->
                            McpFieldBox(
                                label = field.label.resolve(langTag),
                                value = value(field),
                                onValueChange = { connector.updateField(field.id, it) },
                                containerModifier = Modifier.fillMaxWidth(),
                                fieldModifier = Modifier.testTag("mcp-field-${field.id}"),
                                placeholder = field.help?.resolve(langTag),
                                secret = field.secret,
                                enabled = !connecting,
                            )
                        }
                    }
                }
            }
            if (needsConsent) {
                GroupCard(note = S.mcp.connectPackageBody(name = spec.name, version = spec.version, source = spec.source)) {
                    ListRow(
                        EzerIcons.Download,
                        S.mcp.connectPackageTitle,
                        subtitle = "${spec.name} ${spec.version}",
                        first = true,
                        tone = TileTone.Warn,
                    )
                }
            }

            val primaryLabel = (when {
                    needsConsent -> S.mcp.connectPackageConfirm
                    preset.auth == "oauth" -> S.mcp.connectAuthorize
                    form.error != null -> S.mcp.connectRetry
                    else -> S.mcp.connectConnect
                })
            if (connecting) {
                EzerButton(
                    S.mcp.connectCancel,
                    { connector.cancel() },
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    kind = ButtonKind.Secondary,
                    size = ButtonSize.Medium,
                )
                FooterNote(S.mcp.connectConnecting)
            } else {
                EzerButton(
                    primaryLabel,
                    {
                        when {
                            needsConsent -> connector.confirmPackage()
                            preset.auth == "oauth" -> connector.authorize { link -> openInSystemBrowser(context, link) }
                            else -> connector.connect()
                        }
                    },
                    Modifier.fillMaxWidth().padding(top = 4.dp).testTag("mcp-connect-action"),
                    size = ButtonSize.Medium,
                )
                form.error?.let { FooterNote(it, color = c.bad) }
            }

            GroupLabel(S.mcp.connectAbout, Modifier.padding(top = 8.dp))
            GroupCard(note = S.mcp.connectDataNote) {
                ListRow(
                    EzerIcons.External,
                    if (preset.auth == "fields") S.mcp.connectHelp else S.mcp.connectOfficial,
                    first = true,
                    onClick = { openInBrowser(context, preset.officialSource) },
                ) { RowChevron() }
            }
        }
    }
}

/** Where it goes, how it signs in and what it may do, all before anything is connected or downloaded. */
@Composable
internal fun PresetDetails(preset: McpPreset, authLabel: String) {
    val here = preset.transport == "stdio"
    GroupCard(note = if (here) S.mcp.connectMayHere else S.mcp.connectMay) {
        ListRow(null, if (here) S.mcp.connectProgram else S.mcp.connectAddress, subtitle = if (here) preset.command.joinToString(" ") else preset.endpoint,
            first = true, modifier = Modifier.testTag("mcp-connect-address"))
        ListRow(null, S.mcp.connectSignIn, subtitle = if (here && preset.auth == "fields") S.mcp.connectAuthFields else if (here) S.mcp.connectAuthNone else authLabel)
    }
}

@Composable
private fun ConnectSuccess(
    config: McpServerConfig,
    tools: List<String>,
    logos: McpLogos,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    var showTools by remember { mutableStateOf(false) }
    val (icon, brandTile) = mcpServerIcon(config, logos)
    PageScaffold(S.mcp.connectSuccessTitle, onBack) {
        GroupCard {
            ListRow(
                icon,
                config.name,
                subtitle = S.mcp.connectSuccessTools(count = tools.size),
                first = true,
                tone = TileTone.Ok,
                brandTile = brandTile,
            )
        }
        McpToolsFoldCard(
            expanded = showTools,
            onToggle = { showTools = !showTools },
            tools = tools,
        )
        EzerButton(
            S.mcp.connectDone,
            onDone,
            Modifier.fillMaxWidth().padding(top = 4.dp),
            size = ButtonSize.Medium,
        )
    }
}
