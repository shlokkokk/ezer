package com.shlok.ezer.chat.ui

import com.shlok.ezer.ui.components.pageBackground
import com.shlok.ezer.ui.theme.EzerShapes
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.chat.Project
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.WordmarkWeight
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.chat

/** Menu and title on the left, what you can do on the right. The title is the conversation; a tap shows what it used. */
@Composable
internal fun ChatTopBar(
    menuOpen: Boolean,
    liftProgress: () -> Float,
    showMenuButton: Boolean,
    othersRunning: Boolean,
    othersWaiting: Boolean = false,
    title: String?,
    currentProject: Project?,
    canExport: Boolean,
    onHeightChanged: (Int) -> Unit,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onShowUsage: () -> Unit,
    onVoiceCall: (() -> Unit)?,
    onRecords: () -> Unit,
    onTasks: () -> Unit,
    onCallSettings: () -> Unit,
    onExport: () -> Unit,
    onComputer: (() -> Unit)? = null,
) {
    val c = EzerTheme.colors
    val margin = EzerTheme.dims.margin
    Row(
        Modifier.behindMenu(menuOpen, liftProgress).pageBackground(c.bg).onSizeChanged { onHeightChanged(it.height) }
            .fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).heightIn(min = EzerSize.TopBar)
            .padding(start = if (showMenuButton) margin - BarIconAir else margin, end = margin - BarIconAir),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showMenuButton) TopBarIcon(EzerIcons.Menu, S.chat.menu, "chat-menu", badge = othersRunning, waiting = othersWaiting, onClick = onOpenDrawer)
        Column(
            Modifier.weight(1f).heightIn(min = EzerSize.Touch).clip(EzerShapes.Chip)
                .clickable(role = Role.Button, onClickLabel = S.chat.usageTitle, onClick = onShowUsage)
                .testTag("chat-usage-title").padding(horizontal = if (showMenuButton) 4.dp else 0.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                title ?: ChatCopy.APP_TITLE,
                style = if (title == null) EzerType.Title.copy(fontWeight = WordmarkWeight) else EzerType.Title,
                color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (currentProject != null) Row(
                Modifier.testTag("chat-project-pill"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(EzerIcons.Folder, S.design.chatProjectShared, Modifier.size(12.dp), tint = c.ink3)
                Text(currentProject.name, style = EzerType.Hint, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onVoiceCall != null) TopBarIcon(EzerIcons.Wave, S.design.voicecallMenu, "chat-call", onClick = onVoiceCall)
        TopBarIcon(EzerIcons.New, S.design.chatNew, "chat-new", onClick = onNewChat)
        ChatMoreMenu(
            onRecords = onRecords,
            onTasks = onTasks,
            onCallSettings = onCallSettings,
            onExport = onExport.takeIf { canExport },
            onComputer = onComputer.takeIf { canExport },
        )
    }
}

/** Empty space around a bar icon, so the icon itself sits on the page edge. */
private val BarIconAir = (EzerSize.Touch - 24.dp) / 2
