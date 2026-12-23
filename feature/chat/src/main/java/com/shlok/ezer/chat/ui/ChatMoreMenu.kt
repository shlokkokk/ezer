package com.shlok.ezer.chat.ui

import com.shlok.ezer.design.R as DesignR
import androidx.compose.foundation.clickable
import com.shlok.ezer.ui.components.EzerSheet
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.chat.R
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.core.frontdesk.DeskTaskView
import com.shlok.ezer.ui.components.GlassBackdrop
import com.shlok.ezer.ui.components.GlassSurface
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

@Composable
internal fun ChatMoreMenu(
    backdrop: GlassBackdrop?,
    onRecords: () -> Unit,
    onTasks: () -> Unit,
    onCallSettings: () -> Unit,
    onExport: (() -> Unit)? = null,
    
    bare: Boolean = false,
) {
    val c = EzerTheme.colors
    var open by remember { mutableStateOf(false) }
    val label = stringResource(DesignR.string.more)
    Box {
        if (bare) {
            TopBarIcon(EzerIcons.More, label, "chat-more") { open = true }
        } else GlassSurface(modifier = Modifier.size(EzerSize.IconButton), backdrop = backdrop, shape = CircleShape) {
            Box(
                Modifier.fillMaxSize().clip(CircleShape).clickable(onClickLabel = label) { open = true }.testTag("chat-more"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(EzerIcons.More, label, Modifier.size(EzerSize.Icon), tint = c.ink)
            }
        }
        DropdownMenu(open, { open = false }, shape = TopBarShape) {
            MenuRow(R.string.voicecall_records, EzerIcons.Clock, "chat-menu-records") { open = false; onRecords() }
            MenuRow(R.string.chat_menu_tasks, EzerIcons.ListChecks, "chat-menu-tasks") { open = false; onTasks() }
            MenuRow(R.string.voicecall_settings, EzerIcons.Wave, "chat-menu-call-settings") { open = false; onCallSettings() }
            onExport?.let { export -> MenuRow(R.string.export_conversation, EzerIcons.Share, "chat-menu-export") { open = false; export() } }
        }
    }
}

internal val TopBarShape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)

@Composable
internal fun TopBarIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tag: String,
    badge: Boolean = false,
    onClick: () -> Unit,
) {
    val c = EzerTheme.colors
    Box(
        Modifier.size(width = 44.dp, height = EzerSize.IconButton + 4.dp).clip(TopBarShape)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = label, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(EzerSize.Icon), tint = c.ink)
        if (badge) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 9.dp).size(8.dp)
                    .background(c.bg, CircleShape).padding(1.dp).background(c.accent, CircleShape),
            )
        }
    }
}

@Composable
private fun MenuRow(text: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(text)) },
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
        onClick = onClick,
        modifier = Modifier.testTag(tag),
    )
}

internal data class DeskTaskItem(val taskId: String, val goal: String, val view: DeskTaskView?)

internal fun deskTaskItems(exchanges: List<Exchange>, active: List<DeskTaskView>): List<DeskTaskItem> {
    val goals = LinkedHashMap<String, String>()
    exchanges.forEach { ex -> ex.deskCards.forEach { goals.putIfAbsent(it, ex.goal) } }
    active.forEach { goals.putIfAbsent(it.taskId, it.goal.orEmpty()) }
    val views = active.associateBy { it.taskId }
    return goals.map { (id, goal) ->
        val view = views[id]
        DeskTaskItem(id, view?.goal?.takeIf(String::isNotBlank) ?: goal, view)
    }.asReversed()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeskTasksSheet(items: List<DeskTaskItem>, titles: Map<String, String>, onPick: (DeskTaskItem) -> Unit, onDismiss: () -> Unit) {
    val c = EzerTheme.colors
    EzerSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("desk-tasks-sheet")) {
            Text(stringResource(R.string.chat_menu_tasks), Modifier.padding(horizontal = 16.dp), style = EzerType.BodyStrong, color = c.ink)
            if (items.isEmpty()) {
                Text(
                    stringResource(R.string.desk_tasks_empty),
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = EzerType.Caption, color = c.ink3,
                )
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                itemsIndexed(items, key = { _, it -> it.taskId }) { i, item ->
                    val title = item.view?.title?.takeIf(String::isNotBlank) ?: titles[item.taskId] ?: item.goal
                    val phase = item.view?.let { deskPhaseStyle(it) }
                    ListRow(
                        EzerIcons.ListChecks, title,
                        subtitle = item.goal.takeIf { it.isNotBlank() && it != title },
                        first = i == 0,
                        detail = phase?.label,
                        detailColor = phase?.fg ?: c.ink3,
                        onClick = { onPick(item) },
                        modifier = Modifier.testTag("desk-task-item"),
                    )
                }
            }
        }
    }
}
