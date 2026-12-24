package com.shlok.ezer.settings.ui

import com.shlok.ezer.ui.components.LocalOwnerCheck
import com.shlok.ezer.ui.components.HiddenFromScreenshots
import com.shlok.ezer.ui.components.rememberLeave
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.shlok.ezer.settings.EnvVarStore
import com.shlok.ezer.ui.components.BarIconButton
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.KeyboardDismissArea
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.StateCard
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import java.util.Locale
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.settings

internal const val ENV_VAR_MASK = "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022"

internal fun formatEnvVarDisplayValue(value: String, revealed: Boolean): String = when {
    value.isEmpty() -> ""
    revealed -> value
    else -> ENV_VAR_MASK
}

internal fun toggleRevealedKey(revealedKeys: Set<String>, key: String): Set<String> =
    if (key in revealedKeys) revealedKeys - key else revealedKeys + key

internal fun sortedEnvVarEntries(vars: Map<String, String>): List<Map.Entry<String, String>> =
    vars.entries.sortedWith(compareBy({ it.key.lowercase(Locale.ROOT) }, { it.key }))

internal data class EnvVarDraftValidation(
    val trimmedName: String,
    val invalidName: Boolean,
    val willOverwrite: Boolean,
    val canSave: Boolean,
)

internal fun validateEnvVarDraft(
    rawName: String,
    value: String,
    existingKeys: Set<String>,
    originalName: String? = null,
): EnvVarDraftValidation {
    val trimmed = rawName.trim()
    val invalid = trimmed.any { it == '=' || it == '\n' || it == '\r' || it == '\u0000' }
    val willOverwrite = trimmed.isNotEmpty() && !invalid && trimmed != originalName && trimmed in existingKeys
    val canSave = trimmed.isNotEmpty() && !invalid && value.isNotEmpty()
    return EnvVarDraftValidation(
        trimmedName = trimmed,
        invalidName = invalid,
        willOverwrite = willOverwrite,
        canSave = canSave,
    )
}

private sealed interface EnvVarEditorMode {
    data object Add : EnvVarEditorMode
    data class Edit(val originalName: String, val originalValue: String) : EnvVarEditorMode
}

@Composable
fun EnvVarSettingsScreen(store: EnvVarStore, onBack: () -> Unit) {
    remember(store) { store.all() }
    val vars by store.changes.collectAsStateWithLifecycle()
    val entries = remember(vars) { sortedEnvVarEntries(vars) }
    var editor by remember { mutableStateOf<EnvVarEditorMode?>(null) }
    var deletingKey by remember { mutableStateOf<String?>(null) }
    var revealedKeys by remember { mutableStateOf(emptySet<String>()) }

    val owner = LocalOwnerCheck.current
    if (revealedKeys.isNotEmpty()) HiddenFromScreenshots()

    PageScaffold(S.design.envVarsTitle, onBack) {
        if (entries.isEmpty()) {
            StateCard(
                icon = EzerIcons.Code,
                title = S.settings.envVarsEmpty,
                subtitle = S.settings.envVarsEmptySub,
                modifier = Modifier.testTag("env-vars-empty"),
            )
            EzerButton(
                text = S.settings.envVarsAdd,
                onClick = { editor = EnvVarEditorMode.Add },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .testTag("env-vars-add"),
                size = ButtonSize.Medium,
            )
        } else {
            GroupLabel("${S.design.envVarsTitle} · ${entries.size}")
            GroupCard {
                entries.forEachIndexed { index, (name, value) ->
                    EnvVarRow(
                        name = name,
                        value = value,
                        revealed = name in revealedKeys,
                        first = index == 0,
                        onToggleReveal = {
                            val toggle = { revealedKeys = toggleRevealedKey(revealedKeys, name) }
                            if (name in revealedKeys) toggle() else owner.ask(S.design.ownerWhyKey, always = false, toggle)
                        },
                        onEdit = { editor = EnvVarEditorMode.Edit(name, value) },
                        onDelete = { deletingKey = name },
                    )
                }
            }
            EzerButton(
                text = S.settings.envVarsAdd,
                onClick = { editor = EnvVarEditorMode.Add },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .testTag("env-vars-add"),
                size = ButtonSize.Medium,
            )
            FooterNote(S.settings.envVarsEmptySub)
        }
    }

    editor?.let { mode ->
        EnvVarEditorDialog(
            mode = mode,
            existingKeys = vars.keys,
            onSave = { name, value, previousName ->
                store.set(name, value, previousKey = previousName)
                revealedKeys = revealedKeys - setOfNotNull(previousName, name)
                editor = null
            },
            onDismiss = { editor = null },
        )
    }

    deletingKey?.let { keyToDelete ->
        EnvVarDeleteDialog(
            name = keyToDelete,
            onConfirm = {
                store.remove(keyToDelete)
                revealedKeys = revealedKeys - keyToDelete
                deletingKey = null
            },
            onDismiss = { deletingKey = null },
        )
    }
}

@Composable
private fun EnvVarRow(
    name: String,
    value: String,
    revealed: Boolean,
    first: Boolean,
    onToggleReveal: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = EzerTheme.colors
    val displayValue = formatEnvVarDisplayValue(value, revealed)
    val revealLabel = (if (revealed) S.design.hide else S.design.show)
    val editLabel = S.settings.envVarsEdit
    val deleteLabel = S.platform.confirmDelete
    val hiddenLabel = S.settings.envVarsValueHidden

    if (!first) Hairline(start = 16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = EzerSize.RowMin)
            .padding(end = 6.dp)
            .testTag("env-var-row-$name"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier
                .weight(1f)
                .heightIn(min = EzerSize.RowMin)
                .clickable(role = Role.Button, onClickLabel = editLabel, onClick = onEdit)
                .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        ) {
            Text(
                name,
                style = EzerType.Body.copy(fontFamily = FontFamily.Monospace),
                color = c.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (displayValue.isNotEmpty()) {
                Text(
                    displayValue,
                    modifier = Modifier
                        .then(if (revealed) Modifier else Modifier.semantics { contentDescription = hiddenLabel })
                        .testTag("env-var-value-$name"),
                    style = if (revealed) EzerType.Caption.copy(fontFamily = FontFamily.Monospace) else EzerType.Caption,
                    color = if (revealed) c.ink2 else c.ink3,
                    maxLines = if (revealed) 3 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            BarIconButton(
                if (revealed) EzerIcons.EyeOff else EzerIcons.Eye,
                revealLabel,
                onToggleReveal,
                modifier = Modifier.testTag("env-var-reveal-$name"),
                tint = if (revealed) c.accent else c.ink3,
                iconSize = EzerSize.TileIcon,
            )
            BarIconButton(
                EzerIcons.Edit,
                editLabel,
                onEdit,
                modifier = Modifier.testTag("env-var-edit-$name"),
                tint = c.ink3,
                iconSize = EzerSize.TileIcon,
            )
            BarIconButton(
                EzerIcons.Trash,
                deleteLabel,
                onDelete,
                modifier = Modifier.testTag("env-var-delete-$name"),
                tint = c.ink3,
                iconSize = EzerSize.TileIcon,
            )
        }
    }
}

@Composable
private fun EnvVarEditorDialog(
    mode: EnvVarEditorMode,
    existingKeys: Set<String>,
    onSave: (name: String, value: String, previousName: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val originalName = (mode as? EnvVarEditorMode.Edit)?.originalName
    val initialValue = (mode as? EnvVarEditorMode.Edit)?.originalValue.orEmpty()
    var name by remember(mode) { mutableStateOf(originalName.orEmpty()) }
    var value by remember(mode) { mutableStateOf(initialValue) }
    val validation = validateEnvVarDraft(name, value, existingKeys, originalName)
    val leave = rememberLeave(name != originalName.orEmpty() || value != initialValue, onLeave = onDismiss)

    EzerDialog(
        onDismissRequest = leave,
        title = {
            Text(
                if (mode is EnvVarEditorMode.Edit) S.settings.envVarsEdit else S.settings.envVarsAdd,
            )
        },
        text = {
            KeyboardDismissArea {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    EzerTextField(
                        value = name,
                        onValueChange = { name = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .keepsKeyboard()
                            .testTag("env-var-dialog-name"),
                        textStyle = EzerType.Body.copy(fontFamily = FontFamily.Monospace),
                        label = { Text(S.settings.envVarsName) },
                        placeholder = {
                            Text(
                                S.settings.envVarsNamePlaceholder,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        isError = validation.invalidName,
                        supportingText = when {
                            validation.invalidName -> ({ Text(S.settings.envVarsNameInvalid) })
                            validation.willOverwrite -> ({ Text(S.settings.envVarsOverwriteHint) })
                            else -> null
                        },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        singleLine = true,
                    )
                    EzerTextField(
                        value = value,
                        onValueChange = { value = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .keepsKeyboard()
                            .testTag("env-var-dialog-value"),
                        textStyle = EzerType.Body.copy(fontFamily = FontFamily.Monospace),
                        label = { Text(S.settings.envVarsValue) },
                        secret = true,
                        singleLine = true,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(validation.trimmedName, value, originalName) },
                enabled = validation.canSave,
                modifier = Modifier.testTag("env-var-dialog-confirm"),
            ) {
                Text(if (mode is EnvVarEditorMode.Edit) S.design.save else S.design.add)
            }
        },
        dismissButton = {
            TextButton(
                onClick = leave,
                modifier = Modifier.testTag("env-var-dialog-cancel"),
            ) {
                Text(S.design.cancel)
            }
        },
        properties = DialogProperties(dismissOnClickOutside = false),
    )
}

@Composable
private fun EnvVarDeleteDialog(
    name: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.settings.envVarsDeleteTitle(variable = name)) },
        text = { Text(S.settings.envVarsDeleteBody) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("env-var-delete-confirm"),
            ) {
                Text(S.platform.confirmDelete, color = EzerTheme.colors.bad)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("env-var-delete-cancel"),
            ) {
                Text(S.design.cancel)
            }
        },
    )
}
