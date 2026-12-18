package com.shlok.ezer.settings.ui.models

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.R
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.settings.ReasoningOptions
import com.shlok.ezer.settings.RoleChoice
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.theme.EzerShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.draw.clip
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReasoningRow(ui: ModelSetupUi, role: ModelRole, first: Boolean, onSelect: (String?) -> Unit) {
    if (!hasReasoningAction(ui, role)) return
    val cfg = ui.configFor(role) ?: return
    val listed = ui.providerOf(cfg)?.models?.firstOrNull { it.id == cfg.model }
    val options = ReasoningOptions.of(cfg, listed) ?: return
    val selected = ui.roles.reasoningEffort(role)
    var open by remember(role, cfg.providerId, cfg.model) { mutableStateOf(false) }
    ListRow(
        EzerIcons.Route, stringResource(R.string.models_advanced_reasoning), ModelsCopy.roleName(role), first = first,
        onClick = { open = true }, modifier = Modifier.testTag("reasoning-${role.name.lowercase()}"),
    ) {
        RowValue(reasoningLabel(selected))
        RowChevron()
    }
    if (open) EzerDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.model_reasoning_title, ModelsCopy.roleName(role))) },
        text = {
            val c = EzerTheme.colors
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.fillMaxWidth().clip(EzerShapes.Button).background(c.fill)) {
                    (listOf<String?>(null) + options.levels).forEachIndexed { i, effort ->
                        RadioRow(reasoningLabel(effort), selected == effort, {
                            onSelect(effort)
                            open = false
                        }, first = i == 0, modifier = Modifier.testTag("reasoning-option-${effort ?: "default"}"))
                    }
                }
                val notes = listOfNotNull(
                    stringResource(R.string.model_reasoning_note),
                    if (!options.fromProvider) stringResource(R.string.model_reasoning_unknown) else null,
                )
                if (selected != null && selected !in options.levels) Text(stringResource(R.string.model_reasoning_unavailable), style = EzerType.Hint, color = c.warn)
                Text(notes.joinToString("\n"), style = EzerType.Hint, color = c.ink3)
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

internal fun hasReasoningAction(ui: ModelSetupUi, role: ModelRole): Boolean {
    if (ui.roles[role] == RoleChoice.SameAsMain) return false
    val cfg = ui.configFor(role) ?: return false
    val listed = ui.providerOf(cfg)?.models?.firstOrNull { it.id == cfg.model }
    val options = ReasoningOptions.of(cfg, listed) ?: return false
    return options.levels.isNotEmpty() || ui.roles.reasoningEffort(role) != null
}

@Composable
internal fun reasoningLabel(effort: String?): String = when (effort) {
    null -> stringResource(R.string.model_reasoning_default)
    "none" -> stringResource(R.string.model_reasoning_none)
    "minimal" -> stringResource(R.string.model_reasoning_minimal)
    "low" -> stringResource(R.string.model_reasoning_low)
    "medium" -> stringResource(R.string.model_reasoning_medium)
    "high" -> stringResource(R.string.model_reasoning_high)
    "xhigh" -> stringResource(R.string.model_reasoning_xhigh)
    "max" -> stringResource(R.string.model_reasoning_max)
    else -> effort
}
