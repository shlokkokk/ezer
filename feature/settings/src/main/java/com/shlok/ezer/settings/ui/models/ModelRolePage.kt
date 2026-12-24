package com.shlok.ezer.settings.ui.models

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.settings.ModelContextSettings
import com.shlok.ezer.settings.MAX_FALLBACKS
import com.shlok.ezer.settings.RoleChoice
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.BackupItem
import com.shlok.ezer.ui.components.BackupList
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.RowChevron

internal class RolePageActions(
    val choose: () -> Unit = {},
    val editGroup: (String) -> Unit = {},
    val pickBackup: (slot: Int) -> Unit = {},
    val removeBackup: (slot: Int) -> Unit = {},
    val moveBackup: (from: Int, to: Int) -> Unit = { _, _ -> },
    val setReasoningEffort: (String?) -> Unit = {},
    val setModelContext: (String, ModelContextSettings) -> Boolean = { _, _ -> false },
)

/** Everything about one of Ezer's models: which one it is, what takes over when it fails, and how it runs. */
@Composable
internal fun ModelRolePage(ui: ModelSetupUi, role: ModelRole, actions: RolePageActions, onBack: () -> Unit) {
    val choice = ui.roles[role]
    Page(ModelsCopy.roleName(role), onBack) {
        PageIntro(ModelsCopy.roleHint(role))
        GroupCard {
            val line = ModelsCopy.roleLine(ui, role)
            ListRow(
                ModelsCopy.roleIcon(role), if (line.unset) S.settings.roleChoose else line.title, line.subtitle.ifEmpty { null },
                first = true, onClick = actions.choose, modifier = Modifier.testTag("role-model"),
            ) { RowChevron() }
            val group = (choice as? RoleChoice.Group)?.let { c -> ui.groups.firstOrNull { it.id == c.groupId } }
            if (group != null) ListRow(null, S.settings.roleGroupMembers, onClick = { actions.editGroup(group.id) }, modifier = Modifier.testTag("role-group")) { RowChevron() }
        }
        when (choice) {
            RoleChoice.SameAsMain -> FooterNote(sameAsMainNote(ui, role), Modifier.testTag("role-same-note"))
            is RoleChoice.Group -> FooterNote(S.settings.roleGroupNote)
            is RoleChoice.Model -> if (ui.configFor(role) != null) BackupList(
                ui.backupsOf(role), MAX_FALLBACKS, "role-backup", actions.pickBackup, actions.removeBackup, actions.moveBackup,
            )
            else -> Unit
        }
        val thinking = hasReasoningAction(ui, role)
        if (thinking || hasModelContextControl(ui, role)) {
            GroupLabel(S.settings.roleHowItRuns)
            GroupCard {
                ReasoningRow(ui, role, first = true, actions.setReasoningEffort)
                ModelContextRow(ui, role, first = !thinking, actions.setModelContext)
            }
        }
    }
}

internal fun ModelSetupUi.backupsOf(role: ModelRole): List<BackupItem> = roles.fallbacks(role).map { id ->
    val cfg = configOf(id)
    BackupItem(id, cfg?.model ?: ModelsCopy.UNSET, cfg?.let { providerOf(it)?.let(ModelsCopy::providerName) ?: it.name }.orEmpty(), missing = cfg == null)
}

private fun sameAsMainNote(ui: ModelSetupUi, role: ModelRole): String {
    val backups = ui.roles.fallbacks(ModelRole.Main).mapNotNull(ui::configOf).count { role != ModelRole.Vision || it.capabilities.vision }
    return if (backups == 0) S.settings.roleSameAsMainAlone else S.settings.roleSameAsMainNote(backups = backups)
}
