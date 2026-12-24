package com.shlok.ezer.chat.ui

import com.shlok.ezer.ui.components.rememberLeave
import com.shlok.ezer.ui.theme.EzerMotion
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.ExperimentalFoundationApi
import com.shlok.ezer.ui.components.EzerDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import com.shlok.ezer.chat.Project
import com.shlok.ezer.chat.ProjectDeleteImpact
import com.shlok.ezer.chat.ProjectEnvStore
import com.shlok.ezer.chat.ProjectStore
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon

import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.components.KeyboardDismissArea
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.toSize
import com.shlok.ezer.ui.components.keepsKeyboard
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import com.shlok.ezer.ui.components.EzerTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.chat

@Composable
internal fun ProjectsHeader(modifier: Modifier = Modifier, onNewProject: () -> Unit) {
    val c = EzerTheme.colors
    Row(modifier.fillMaxWidth().padding(end = SectionActionEnd), verticalAlignment = Alignment.Bottom) {
        Box(Modifier.weight(1f)) { SectionLabel(S.chat.drawerProjects) }
        Row(
            Modifier.clip(NavShape).clickable(role = Role.Button, onClick = onNewProject)
                .padding(start = 10.dp, end = SectionActionInner, top = 8.dp, bottom = 4.dp).testTag("drawer-projects-new"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(EzerIcons.Plus, null, Modifier.size(12.dp), tint = c.ink2)
            Text(S.chat.drawerProjectNewShort, style = EzerType.Hint, color = c.ink2)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ProjectGroupHeader(
    project: Project,
    count: Int,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onNewChat: () -> Unit,
    onActions: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val turn by animateFloatAsState(if (collapsed) 0f else 90f, EzerMotion.standard(EzerTheme.reduceMotion), label = "project-fold")
    val c = EzerTheme.colors
    val haptic = LocalHapticFeedback.current
    val bounds = remember { mutableStateOf(Rect.Zero) }
    Row(
        modifier.drawerArrives().padding(horizontal = DrawerRowOuter).fillMaxWidth()
            .onGloballyPositioned { bounds.value = Rect(it.positionInWindow(), it.size.toSize()) }
            .clip(NavShape)
            .combinedClickable(
                onLongClickLabel = S.chat.drawerProjectActions,
                onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onActions(bounds.value) },
                onClick = onToggle,
            )
            .height(DrawerRowHeight)
            .padding(start = DrawerRowInner, end = DrawerRowInner - (ProjectAddTarget - 16.dp) / 2)
            .testTag("project-header"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(DrawerIconColumn), contentAlignment = Alignment.Center) {
            Icon(EzerIcons.Folder, null, Modifier.size(16.dp), tint = c.ink)
        }
        Spacer(Modifier.width(DrawerIconGap))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(project.name, Modifier.weight(1f, fill = false).testTag("project-name"), style = ConversationTitleCurrent, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(EzerIcons.Chevron, null, Modifier.size(12.dp).graphicsLayer { rotationZ = turn }, tint = c.ink3)
            if (collapsed && count > 0) Text("$count", style = EzerType.Hint, color = c.ink3, maxLines = 1, softWrap = false)
        }
        Box(
            Modifier.size(ProjectAddTarget).clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = S.chat.drawerProjectNewChat, onClick = onNewChat)
                .testTag("project-new-chat"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(EzerIcons.Plus, S.chat.drawerProjectNewChat, Modifier.size(16.dp), tint = c.ink2)
        }
    }
}

private val ProjectAddTarget = 32.dp

@Composable
internal fun ProjectNameDialog(
    title: String,
    initial: String,
    confirmTag: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    
    description: String? = null,
    placeholder: String = S.chat.drawerProjectNameHint,
) {
    var value by remember(initial) { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val trimmed = value.text.trim()
    val tooLong = trimmed.length > ProjectStore.MAX_NAME
    val ok = trimmed.isNotEmpty() && !tooLong
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            KeyboardDismissArea {
                Column {
                description?.let { Text(it, Modifier.padding(bottom = 14.dp), style = EzerType.Body, color = EzerTheme.colors.ink2) }
                EzerTextField(
                    value, { value = it },
                    Modifier.fillMaxWidth().focusRequester(focus).keepsKeyboard().testTag("project-name-field"),
                    placeholder = { Text(placeholder) },
                    singleLine = true,
                    isError = tooLong,
                    supportingText = if (tooLong) ({ Text(S.chat.drawerProjectNameTooLong(most = ProjectStore.MAX_NAME)) }) else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (ok) onSave(value.text.trim()) }),
                )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(value.text.trim()) }, Modifier.testTag(confirmTag), enabled = ok) {
                Text(S.design.save)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S.design.cancel) } },
    )
}

@Composable
internal fun ProjectEnvDialog(project: Project, store: ProjectEnvStore, onDismiss: () -> Unit) {
    val saved = remember(project.id) { ProjectEnvStore.format(store.get(project.id)) }
    var value by remember(project.id) { mutableStateOf(TextFieldValue(saved)) }
    var badLine by remember(project.id) { mutableStateOf<String?>(null) }
    val leave = rememberLeave(value.text != saved, onLeave = onDismiss)
    EzerDialog(
        onDismissRequest = leave,
        title = { Text(S.chat.drawerProjectEnvTitle(project = project.name)) },
        text = {
            KeyboardDismissArea {
                EzerTextField(
                    value, { value = it; badLine = null },
                    Modifier.fillMaxWidth().keepsKeyboard().testTag("project-env-field"),
                    placeholder = { Text("API_KEY=...") },
                    minLines = 4,
                    maxLines = 10,
                    isError = badLine != null,
                    supportingText = {
                        Text(badLine?.let { S.chat.drawerProjectEnvInvalid(lines = it) } ?: S.chat.drawerProjectEnvHint)
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                ProjectEnvStore.parse(value.text)
                    .onFailure { badLine = it.message.orEmpty() }
                    .onSuccess { vars -> store.set(project.id, vars).onSuccess { onDismiss() }.onFailure { badLine = it.message.orEmpty() } }
            }, Modifier.testTag("confirm-project-env")) {
                Text(S.design.save)
            }
        },
        dismissButton = { TextButton(onClick = leave) { Text(S.design.cancel) } },
    )
}

@Composable
internal fun DeleteProjectDialog(
    project: Project,
    impact: ProjectDeleteImpact,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val body = listOfNotNull(
        S.chat.drawerProjectDeleteBody(project = project.name),
        if (impact.runningTasks > 0) S.chat.drawerDeleteManyRunning(count = impact.runningTasks) else null,
        if (impact.schedules > 0) S.chat.drawerDeleteManySchedules(schedules = impact.schedules) else null,
        if (impact.keptChildren > 0) S.chat.drawerDeleteManyChildren(count = impact.keptChildren) else null,
    ).joinToString("\n")
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.chat.drawerProjectDeleteTitle) },
        text = { Text(body, Modifier.testTag("delete-project-body")) },
        confirmButton = {
            TextButton(onClick = onConfirm, Modifier.testTag("confirm-delete-project")) {
                Text(S.platform.confirmDelete, color = EzerTheme.colors.bad)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S.design.cancel) } },
    )
}
