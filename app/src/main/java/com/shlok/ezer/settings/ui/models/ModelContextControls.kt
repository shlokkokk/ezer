package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerTextField
import androidx.compose.foundation.layout.padding
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.components.InputRow
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.settings.ModelContextSettings
import com.shlok.ezer.settings.MODEL_READ_TIMEOUT_SECONDS
import com.shlok.ezer.settings.ModelOption
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.RoleChoice
import com.shlok.ezer.ui.components.CapabilityTag
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.components.TagTone
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

internal fun hasModelContextControl(ui: ModelSetupUi, role: ModelRole): Boolean =
    (ui.roles[role] is RoleChoice.Model || ui.roles[role] is RoleChoice.Group) && ui.configFor(role) != null

@Composable
internal fun ModelContextRow(ui: ModelSetupUi, role: ModelRole, first: Boolean, onSave: (String, ModelContextSettings) -> Boolean) {
    if (!hasModelContextControl(ui, role)) return
    val cfg = ui.configFor(role) ?: return
    val saved = ui.providerOf(cfg)?.contextSettings?.get(cfg.model) ?: ModelContextSettings()
    var open by rememberSaveable(cfg.id) { mutableStateOf(false) }
    ListRow(
        EzerIcons.Data, stringResource(R.string.model_context_title), ModelsCopy.roleName(role), first = first,
        onClick = { open = true }, modifier = Modifier.testTag("context-${role.name.lowercase()}"),
    ) { RowChevron() }
    if (!open) return
    ModelContextDialog(cfg, saved, "context", { settings -> onSave(cfg.id, settings) }) {
        open = false
    }
}

@Composable
internal fun ModelContextDialog(
    cfg: ProviderConfig, saved: ModelContextSettings, tagPrefix: String,
    onSave: (ModelContextSettings) -> Boolean, onDismiss: () -> Unit,
) {
    var window by rememberSaveable(cfg.id) { mutableStateOf(saved.windowTokens?.toString().orEmpty()) }
    var trigger by rememberSaveable(cfg.id) { mutableStateOf(saved.triggerTokens?.toString().orEmpty()) }
    var readTimeout by rememberSaveable(cfg.id) { mutableStateOf(saved.readTimeoutSeconds?.toString().orEmpty()) }
    var saveFailed by remember { mutableStateOf(false) }
    fun positiveInt(text: String) = text.trim().takeIf { it.all { c -> c in '0'..'9' } }?.toIntOrNull()?.takeIf { it > 0 }
    val settings = ModelContextSettings(positiveInt(window), positiveInt(trigger),
        positiveInt(readTimeout)?.takeIf { it in MODEL_READ_TIMEOUT_SECONDS })
    val modelWindow = cfg.capabilities.contextTokens
    val limits = settings.limits(modelWindow)
    val badWindow = window.isNotBlank() && settings.windowTokens == null
    val badTrigger = trigger.isNotBlank() && (settings.triggerTokens == null || (!badWindow && settings.triggerTokens != limits.trigger))
    val badReadTimeout = readTimeout.isNotBlank() && settings.readTimeoutSeconds == null
    val keyboard = KeyboardOptions(keyboardType = KeyboardType.Number)
    EzerDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.imePadding(),
        title = { Text(stringResource(R.string.model_context_title)) },
        text = {
            val c = EzerTheme.colors
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${cfg.model} · ${stringResource(R.string.model_context_note)}", style = EzerType.Hint, color = c.ink3)
                Column(Modifier.fillMaxWidth().clip(EzerShapes.Button).background(c.fill)) {
                    InputRow(stringResource(R.string.model_context_window), window, { window = it; saveFailed = false },
                        modelWindow.toString(), first = true, keyboard = KeyboardType.Number,
                        labelWidth = 150.dp, modifier = Modifier.testTag("$tagPrefix-window"))
                    InputRow(stringResource(R.string.model_context_trigger), trigger, { trigger = it; saveFailed = false },
                        limits.trigger.toString(), keyboard = KeyboardType.Number,
                        labelWidth = 150.dp, modifier = Modifier.testTag("$tagPrefix-trigger"))
                    InputRow(stringResource(R.string.model_context_read_timeout), readTimeout, { readTimeout = it; saveFailed = false },
                        "120", keyboard = KeyboardType.Number,
                        labelWidth = 150.dp, modifier = Modifier.testTag("context-read-timeout"))
                }
                val problem = when {
                    badWindow || badTrigger -> stringResource(R.string.model_context_integer)
                    badReadTimeout -> "${stringResource(R.string.model_context_integer)} (1–${MODEL_READ_TIMEOUT_SECONDS.last})"
                    saveFailed -> stringResource(R.string.model_context_save_failed)
                    else -> null
                }
                if (problem != null) Text(problem, style = EzerType.Hint, color = c.bad)
                if (!badWindow && (trigger.isBlank() || settings.triggerTokens != null)) Text(
                    stringResource(R.string.model_context_effective, limits.window, limits.trigger) +
                        if (limits.usable > 0) " · " + stringResource(R.string.model_context_range, limits.minTrigger.coerceAtLeast(1), limits.usable) else "",
                    Modifier.testTag("$tagPrefix-effective"), style = EzerType.Hint, color = c.ink3)
                Text(stringResource(R.string.reset), Modifier.clip(EzerShapes.Chip)
                    .clickable { window = ""; trigger = ""; readTimeout = ""; saveFailed = false }
                    .padding(vertical = 6.dp), style = EzerType.Label, color = c.ink2)
            }
        },
        confirmButton = { TextButton(onClick = {
            if (onSave(settings)) onDismiss() else saveFailed = true
        }, enabled = !badWindow && !badTrigger && !badReadTimeout, modifier = Modifier.testTag("$tagPrefix-save")) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Tags(o: ModelOption, forVision: Boolean = false, accent: Boolean = true) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ModelSetupCopy.tags(o, forVision).forEach { (text, strong) -> CapabilityTag(text, if (strong && accent) TagTone.Accent else TagTone.Neutral) }
    }
}

internal val ModelIdStyle = EzerType.Value.copy(fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace)
