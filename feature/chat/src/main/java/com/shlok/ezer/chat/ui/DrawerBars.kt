package com.shlok.ezer.chat.ui

import com.shlok.ezer.ui.components.DrawnCheck
import com.shlok.ezer.ui.components.DirectionalIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material3.TextButton
import com.shlok.ezer.chat.DeleteBatch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.components.UpdateDot
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.chat

@Composable
internal fun HeaderAction(text: String, tag: String, color: Color, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.testTag(tag), contentPadding = PaddingValues(horizontal = 10.dp)) {
        Text(text, style = EzerType.Label, color = color)
    }
}

@Composable
internal fun ArchiveHeader(count: Int, onBack: () -> Unit) {
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(NavShape).clickable(role = Role.Button, onClick = onBack)
            .padding(start = 12.dp, end = 20.dp, top = 8.dp, bottom = 4.dp)
            .testTag("drawer-archive-back"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(EzerIcons.Back, null, Modifier.size(16.dp), tint = c.ink2)
        Text(S.chat.drawerArchived, Modifier.weight(1f), style = SectionText, color = c.ink3)
        if (count > 0) {
            Text(S.chat.drawerArchivedCount(count = count), style = EzerType.Hint, color = c.ink3, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
internal fun ArchiveEmpty() {
    Text(
        S.chat.drawerArchiveEmpty,
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 16.dp),
        style = EzerType.Body, color = EzerTheme.colors.ink3, textAlign = TextAlign.Center,
    )
}

@Composable
internal fun ArchiveEntry(count: Int, onClick: () -> Unit) {
    val c = EzerTheme.colors
    Row(
        Modifier.drawerArrives().fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp)
            .clip(NavShape).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("drawer-archive"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(EzerIcons.Archive, null, Modifier.size(16.dp), tint = c.ink3)
        Text(S.chat.drawerArchived, Modifier.weight(1f), style = EzerType.Body, color = c.ink2, maxLines = 1)
        Text("$count", Modifier.testTag("drawer-archive-count"), style = EzerType.Hint, color = c.ink3, maxLines = 1, softWrap = false)
        DirectionalIcon(EzerIcons.Chevron, null, Modifier.size(10.dp), tint = c.ink3)
    }
}

@Composable
internal fun SelectBar(
    selectedCount: Int, allSelected: Boolean, onSelectAll: () -> Unit,
    archived: Boolean?, onArchive: () -> Unit, onUnarchive: () -> Unit, onDelete: () -> Unit,
) {
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().drawBehind { drawLine(c.hair, Offset(0f, 0f), Offset(size.width, 0f), 0.5.dp.toPx()) }
            .padding(start = 20.dp, end = 8.dp, top = 2.dp, bottom = 2.dp).testTag("drawer-select-bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            S.design.drawerSelectedCount(count = selectedCount), Modifier.weight(1f),
            style = EzerType.Label, color = c.ink2, maxLines = 1, softWrap = false,
        )
        TextButton(onClick = onSelectAll, modifier = Modifier.testTag("drawer-select-all")) {
            Text(if (allSelected) S.chat.drawerSelectNone else S.chat.drawerSelectAll, style = EzerType.Label, color = c.accent)
        }
        if (archived == true) {
            TextButton(onClick = onUnarchive, enabled = selectedCount > 0, modifier = Modifier.testTag("drawer-unarchive-selected")) {
                Text(S.chat.drawerUnarchive, style = EzerType.Label, color = if (selectedCount > 0) c.accent else c.ink3)
            }
        } else if (archived == false) {
            TextButton(onClick = onArchive, enabled = selectedCount > 0, modifier = Modifier.testTag("drawer-archive-selected")) {
                Text(S.chat.drawerArchive, style = EzerType.Label, color = if (selectedCount > 0) c.accent else c.ink3)
            }
        }
        TextButton(onClick = onDelete, enabled = selectedCount > 0, modifier = Modifier.testTag("drawer-delete-selected")) {
            Text(S.platform.confirmDelete, style = EzerType.Label, color = if (selectedCount > 0) c.bad else c.ink3)
        }
    }
}

@Composable
internal fun ArchiveStatusBar(batch: ArchiveBatch) {
    val c = EzerTheme.colors
    val text = when {
        batch.archived <= 0 -> S.chat.drawerArchiveManySkipped(skipped = batch.skipped)
        batch.skipped <= 0 -> S.chat.drawerArchiveManyDone(archived = batch.archived)
        else -> S.chat.drawerArchiveManyDone(archived = batch.archived) + " · " +
            S.chat.drawerArchiveManySkipped(skipped = batch.skipped)
    }
    Row(
        Modifier.fillMaxWidth().drawBehind { drawLine(c.hair, Offset(0f, 0f), Offset(size.width, 0f), 0.5.dp.toPx()) }
            .padding(horizontal = 20.dp, vertical = 10.dp).testTag("drawer-archive-status"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(EzerIcons.Archive, null, Modifier.size(14.dp), tint = if (batch.archived > 0) c.ok else c.ink3)
        Text(text, style = EzerType.Hint, color = c.ink2, maxLines = 2)
    }
}

@Composable
internal fun ArchiveUndoBar(undo: ArchiveUndo, onUndo: () -> Unit) {
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().drawBehind { drawLine(c.hair, Offset(0f, 0f), Offset(size.width, 0f), 0.5.dp.toPx()) }
            .padding(start = 20.dp, end = 8.dp, top = 2.dp, bottom = 2.dp).testTag("drawer-archive-undo"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(if (undo.deleted) EzerIcons.Trash else EzerIcons.Archive, null, Modifier.size(14.dp), tint = c.ink3)
        Text(
            if (undo.deleted) S.chat.drawerDeletedOne(title = undo.title) else S.chat.drawerArchiveDone(title = undo.title), Modifier.weight(1f),
            style = EzerType.Hint, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        TextButton(onClick = onUndo, modifier = Modifier.testTag("drawer-archive-undo-action")) {
            Text(S.design.undo, style = EzerType.Label, color = c.accent)
        }
    }
}

@Composable
internal fun DeleteStatusBar(batch: DeleteBatch) {
    val c = EzerTheme.colors
    val deleted = batch.done - batch.failed
    val text = when {
        !batch.finished -> S.chat.drawerDeleteProgress(total = batch.total)
        batch.failed == 0 -> S.chat.drawerDeleteDone(deleted = deleted)
        else -> S.chat.drawerDeletePartial(deleted = deleted, failed = batch.failed)
    }
    Row(
        Modifier.fillMaxWidth().drawBehind { drawLine(c.hair, Offset(0f, 0f), Offset(size.width, 0f), 0.5.dp.toPx()) }
            .padding(horizontal = 20.dp, vertical = 10.dp).testTag("drawer-delete-status"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (batch.finished) {
            if (batch.failed == 0) DrawnCheck(c.ok, Modifier.size(14.dp))
            else Icon(EzerIcons.Exclaim, null, Modifier.size(14.dp), tint = c.bad)
        }
        Text(text, style = EzerType.Hint, color = c.ink2, maxLines = 2)
    }
}

@Composable
internal fun NavEntry(
    icon: ImageVector, text: String, modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true, dot: Boolean = false, onClick: () -> Unit,
) {
    val c = EzerTheme.colors
    Row(
        modifier.height(46.dp).clip(NavShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, Modifier.size(EzerSize.Icon), tint = c.ink2)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text, style = EzerType.Body, color = c.ink, maxLines = 1, softWrap = false)
            if (dot) UpdateDot()
        }
    }
}

@Composable
internal fun UpdateButton(onClick: () -> Unit) {
    val c = EzerTheme.colors
    Row(
        Modifier.height(36.dp).clip(CircleShape).background(c.ink)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 11.dp, end = 14.dp)
            .testTag("drawer-update"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(EzerIcons.Up, null, Modifier.size(16.dp), tint = c.surface)
        Text(S.chat.drawerUpdate, style = EzerType.Body.copy(fontWeight = FontWeight.Medium), color = c.surface, maxLines = 1)
    }
}

@Composable
internal fun SettingsButton(dot: Boolean, onClick: () -> Unit) =
    DrawerButton(EzerIcons.Gear, S.design.settingsTitle, "drawer-settings", onClick, if (dot) "drawer-settings-dot" else null)

@Composable
internal fun NewChatButton(onClick: () -> Unit) = DrawerButton(EzerIcons.New, S.design.chatNew, "drawer-new", onClick)

/** [dotTag] shows a red dot: something behind this button needs attention. */
@Composable
private fun DrawerButton(icon: ImageVector, label: String, tag: String, onClick: () -> Unit, dotTag: String? = null) {
    val c = EzerTheme.colors
    Box(
        Modifier.size(EzerSize.Touch).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(24.dp), tint = c.ink)
        if (dotTag != null) Box(
            Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp).size(12.dp)
                .background(c.bg, CircleShape).padding(2.dp).background(c.bad, CircleShape).testTag(dotTag),
        )
    }
}

internal val SectionActionInner = 6.dp
internal val SectionActionEnd = DrawerEdge - SectionActionInner

@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier.padding(start = DrawerEdge, end = DrawerEdge, top = DrawerSectionTop, bottom = 6.dp),
        style = SectionText, color = EzerTheme.colors.ink3,
    )
}
