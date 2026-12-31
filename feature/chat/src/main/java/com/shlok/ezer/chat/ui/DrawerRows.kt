package com.shlok.ezer.chat.ui

import com.shlok.ezer.ui.components.fieldName
import com.shlok.ezer.ui.components.FoundText
import com.shlok.ezer.ui.components.pressScale
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.ExperimentalFoundationApi
import com.shlok.ezer.ui.components.EzerDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import com.shlok.ezer.chat.DeleteImpact
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon

import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.chat

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationEntry(
    item: DrawerConversation,
    onOpen: (DrawerConversation) -> Unit,
    onActions: (DrawerConversation, Rect) -> Unit,
    
    terms: List<String> = emptyList(),
    selecting: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: (DrawerConversation) -> Unit = {},
    
    showArchivedMark: Boolean = true,
    
    showProjectMark: Boolean = false,
    
    indent: Dp = 0.dp,
    modifier: Modifier = Modifier,
    swipe: ((DrawerConversation, SwipeAct) -> Boolean)? = null,
) {
    val c = EzerTheme.colors
    val deletable = item.id != null
    val selectable = selecting && deletable
    val haptic = LocalHapticFeedback.current
    val bounds = remember { mutableStateOf(Rect.Zero) }
    val row: @Composable () -> Unit = {
        val touch = remember { MutableInteractionSource() }
        Column(
            Modifier.drawerArrives().padding(start = DrawerRowOuter + indent, end = DrawerRowOuter).fillMaxWidth()
                .onGloballyPositioned { bounds.value = Rect(it.positionInWindow(), it.size.toSize()) }
                .pressScale(enabled = !selecting, interactionSource = touch)
                .background(c.bg, NavShape)
                .then(if (item.current) Modifier.background(c.fill, NavShape) else Modifier)
                .clip(NavShape)
                .then(
                    when {
                        selectable -> Modifier.toggleable(value = selected, role = Role.Checkbox, onValueChange = { onToggleSelect(item) })
                        selecting -> Modifier
                        deletable -> Modifier.combinedClickable(
                            interactionSource = touch, indication = LocalIndication.current,
                            onClickLabel = null,
                            onLongClickLabel = S.chat.drawerActions,
                            onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onActions(item, bounds.value) },
                            onClick = { if (item.enabled) onOpen(item) },
                        )
                        else -> Modifier.clickable(enabled = item.enabled, onClick = { onOpen(item) })
                    },
                )
                .testTag("conversation-row")
                .alpha(if (item.enabled || selectable) 1f else 0.45f)
                .padding(horizontal = DrawerRowInner, vertical = (DrawerRowHeight - 22.dp) / 2),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (selectable) SelectMark(selected)
                Box(Modifier.weight(1f)) { ConversationRowContent(item, terms, showArchivedMark, showProjectMark) }
            }
        }
    }
    SwipeRow(enabled = swipe != null && !selecting && item.id != null && !item.running, onAct = { swipe?.invoke(item, it) == true }, modifier) { row() }
}

@Composable
private fun SelectMark(selected: Boolean) {
    val c = EzerTheme.colors
    Box(
        Modifier.size(20.dp).clip(CircleShape)
            .then(if (selected) Modifier.background(c.accent) else Modifier)
            .border(1.5.dp, if (selected) c.accent else c.edge, CircleShape)
            .testTag("conversation-check"),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(EzerIcons.Check, null, Modifier.size(13.dp), tint = c.onAccent)
    }
}

@Composable
internal fun ConversationRowContent(
    item: DrawerConversation,
    terms: List<String> = emptyList(),
    showArchivedMark: Boolean = true,
    showProjectMark: Boolean = false,
) {
    val c = EzerTheme.colors
    val inTitle = remember(item.title, terms) { matchRanges(item.title, terms) }
    val showProjectName = showProjectMark && !item.projectName.isNullOrBlank()
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            if (item.running) Box(Modifier.size(7.dp).background(if (item.waiting) c.warnSolid else c.accent, CircleShape))
            if (item.pinned) Icon(EzerIcons.Pin, S.chat.drawerPinnedMark, Modifier.size(14.dp).testTag("conversation-pin"), tint = c.ink3)
            if (showProjectMark && item.projectId != null && !showProjectName) Icon(EzerIcons.Folder, S.design.chatProjectShared, Modifier.size(14.dp).testTag("conversation-project"), tint = c.ink3)
            if (item.branch) Icon(EzerIcons.Route, S.chat.branchOrigin, Modifier.size(14.dp).testTag("conversation-branch"), tint = c.ink3)
            if (item.archived && showArchivedMark) Icon(EzerIcons.Archive, S.chat.drawerArchived, Modifier.size(14.dp).testTag("conversation-archived"), tint = c.ink3)
            FoundText(
                item.title, inTitle, Modifier.weight(1f, fill = item.site == null), style = if (item.current) ConversationTitleCurrent else ConversationTitle,
                color = if (inTitle.isEmpty()) c.ink else c.ink2, maxLines = 1,
            )
            if (item.site != null) {
                Text(
                    webPageLabel, Modifier.background(c.accentSoft, RoundedCornerShape(EzerRadius.BubbleTail)).padding(horizontal = 6.dp).testTag("conversation-web"),
                    style = ConversationTag, color = c.accent, maxLines = 1,
                )
                Box(Modifier.weight(1f))
            }
            if (item.time.isNotEmpty()) {
                Text(item.time, Modifier.padding(start = 5.dp).testTag("conversation-time"), style = ConversationTime, color = c.ink3, maxLines = 1, softWrap = false)
            }
        }
        val sub = item.subtitle.ifEmpty { item.site.orEmpty() }
        if (showProjectName || sub.isNotEmpty()) {
            Row(
                Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (showProjectName) {
                    Icon(EzerIcons.Folder, S.design.chatProjectShared, Modifier.size(12.dp).testTag("conversation-project"), tint = c.ink2)
                    Text(
                        item.projectName!!,
                        Modifier.weight(1f, fill = false),
                        style = ConversationTime, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (sub.isNotEmpty()) Text("·", style = ConversationTime, color = c.ink3)
                }
                if (sub.isNotEmpty()) {
                    val inSub = remember(sub, terms) { matchRanges(sub, terms) }
                    // The line is only below the title, unless the words are found here alone.
                    FoundText(sub, inSub, Modifier.weight(1f, fill = !showProjectName), style = ConversationTime, color = if (item.waiting) c.warn else c.ink3, maxLines = 1, pen = inTitle.isEmpty())
                }
            }
        }
    }
}

@Composable
internal fun RenameConversationDialog(title: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var value by remember(title) { mutableStateOf(TextFieldValue(title, TextRange(0, title.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val ok = value.text.isNotBlank()
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.chat.drawerRenameTitle) },
        text = {
            KeyboardDismissArea {
                EzerTextField(
                    value, { value = it }, Modifier.fillMaxWidth().focusRequester(focus).keepsKeyboard().fieldName(S.chat.drawerRenameTitle).testTag("rename-conversation-field"),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (ok) onSave(value.text.trim()) }),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(value.text.trim()) }, Modifier.testTag("confirm-rename-conversation"), enabled = ok) {
                Text(S.design.save)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S.design.cancel) } },
    )
}

@Composable
internal fun DeleteConversationDialog(title: String, impact: DeleteImpact, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val body = listOfNotNull(
        S.chat.drawerDeleteBody(title = title),
        if (impact.runningTask) S.chat.drawerDeleteRunning else null,
        if (impact.schedules > 0) S.chat.drawerDeleteSchedules(schedules = impact.schedules) else null,
        if (impact.keptChildren > 0) S.chat.drawerDeleteChildren(count = impact.keptChildren) else null,
    ).joinToString("\n")
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.chat.drawerDeleteTitle) },
        text = { Text(body, Modifier.testTag("delete-conversation-body")) },
        confirmButton = {
            TextButton(onClick = onConfirm, Modifier.testTag("confirm-delete-conversation")) {
                Text(S.platform.confirmDelete, color = EzerTheme.colors.bad)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S.design.cancel) } },
    )
}

@Composable
internal fun DeleteManyConversationsDialog(
    count: Int, runningTasks: Int, schedules: Int,
    onConfirm: () -> Unit, onDismiss: () -> Unit,
    keptChildren: Int = 0,
) {
    val body = listOfNotNull(
        S.chat.drawerDeleteManyBody(count = count),
        if (runningTasks > 0) S.chat.drawerDeleteManyRunning(count = runningTasks) else null,
        if (schedules > 0) S.chat.drawerDeleteManySchedules(schedules = schedules) else null,
        if (keptChildren > 0) S.chat.drawerDeleteManyChildren(count = keptChildren) else null,
    ).joinToString("\n")
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.chat.drawerDeleteManyTitle) },
        text = { Text(body, Modifier.testTag("delete-many-conversation-body")) },
        confirmButton = {
            TextButton(onClick = onConfirm, Modifier.testTag("confirm-delete-many-conversation")) {
                Text(S.platform.confirmDelete, color = EzerTheme.colors.bad)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, Modifier.testTag("dismiss-delete-many-conversation")) {
                Text(S.design.cancel)
            }
        },
    )
}
