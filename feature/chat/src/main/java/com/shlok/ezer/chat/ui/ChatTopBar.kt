package com.shlok.ezer.chat.ui

import com.shlok.ezer.design.R as DesignR
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.chat.R
import com.shlok.ezer.chat.Project
import com.shlok.ezer.ui.components.GlassBackdrop
import com.shlok.ezer.ui.components.GlassSurface
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.WordmarkWeight

@Composable
internal fun ChatTopBar(
    backdrop: GlassBackdrop?,
    menuOpen: Boolean,
    liftProgress: () -> Float,
    showMenuButton: Boolean,
    othersRunning: Boolean,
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
) {
    val c = EzerTheme.colors
    val topFade = c.bg.let { bg -> remember(bg) { Brush.verticalGradient(0f to bg, 0.4f to bg, 1f to bg.copy(alpha = 0f)) } }
    Column(Modifier.behindMenu(menuOpen, liftProgress).background(topFade).onSizeChanged { onHeightChanged(it.height) }) {
        Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                GlassSurface(backdrop = backdrop, modifier = Modifier.align(Alignment.CenterStart), shape = TopBarShape) {
                    Row(Modifier.padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (showMenuButton) {
                            TopBarIcon(EzerIcons.Menu, stringResource(R.string.chat_menu), "chat-menu", badge = othersRunning, onClick = onOpenDrawer)
                        }
                        TopBarIcon(EzerIcons.New, stringResource(DesignR.string.chat_new), "chat-new", onClick = onNewChat)
                    }
                }
                GlassSurface(backdrop = backdrop, modifier = Modifier.align(Alignment.Center), shape = TopBarShape) {
                    Row(
                        Modifier.clip(TopBarShape).clickable(role = Role.Button, onClickLabel = stringResource(R.string.chat_usage_title)) { onShowUsage() }
                            .testTag("chat-usage-title").height(EzerSize.IconButton + 4.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(ChatCopy.APP_TITLE, style = EzerType.Title.copy(fontWeight = WordmarkWeight), color = c.ink, maxLines = 1)
                    }
                }
                GlassSurface(backdrop = backdrop, modifier = Modifier.align(Alignment.CenterEnd), shape = TopBarShape) {
                    Row(Modifier.padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (onVoiceCall != null) {
                            TopBarIcon(EzerIcons.Wave, stringResource(DesignR.string.voicecall_menu), "chat-call", onClick = onVoiceCall)
                        }
                        ChatMoreMenu(
                            backdrop,
                            onRecords = onRecords,
                            onTasks = onTasks,
                            onCallSettings = onCallSettings,
                            onExport = onExport.takeIf { canExport },
                            bare = true,
                        )
                    }
                }
            }
            if (currentProject != null) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    GlassSurface(backdrop = backdrop, modifier = Modifier.testTag("chat-project-pill")) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(EzerIcons.Folder, stringResource(DesignR.string.chat_project_shared), Modifier.size(12.dp), tint = c.ink2)
                            Text(currentProject.name, style = EzerType.Hint, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
