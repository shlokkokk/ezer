package com.shlok.ezer.chat.ui

import com.shlok.ezer.ui.components.SheetHandleHeight
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.components.EzerSheet
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.Icon
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.core.engine.knowledge.FrontMatter
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.settings.RecommendedTask
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.DirectionalIcon
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerCard
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.chat
import com.shlok.ezer.strings.platform

internal data class PlusSkill(val name: String, val display: String, val description: String)

private enum class PlusView { Main, Photos, Skills, Tasks }

private val PlusInset = 12.dp

internal fun readClipboardText(context: Context): String? {
    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatPlusSheet(
    selected: List<PendingAttachment>,
    
    canAttach: Boolean = true,
    
    mainModel: MainModelUi = MainModelUi(),
    onMainModel: () -> Unit = {},
    
    onThinking: () -> Unit = {},
    approval: ApprovalUi = ApprovalUi(),
    onApproval: () -> Unit = {},
    onDismiss: () -> Unit,
    onPicked: (List<String>) -> Unit,
    onToggle: (PendingAttachment) -> Boolean,
    onFull: () -> Unit,
    onDeviceFiles: (() -> Unit)?,
    onPaste: () -> Unit,
    
    onTeach: (() -> Unit)?,
    tasks: List<RecommendedTask>,
    onPickTask: (RecommendedTask) -> Unit,
    onPickSkill: (PlusSkill) -> Unit,
) {
    val context = LocalContext.current
    val attach = rememberAttachLaunchers(onPicked, onToggle, onFull, onDeviceFiles)
    var view by remember { mutableStateOf(PlusView.Main) }
    val skills by produceState<List<PlusSkill>?>(null, view) {
        if (view == PlusView.Skills && value == null) {
            value = withContext(Dispatchers.IO) { loadSkills(context) }
        }
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val c = EzerTheme.colors
    EzerSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = c.bg,
        scrimColor = Color.Black.copy(alpha = 0.28f),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val body = (maxHeight * 0.82f - SheetHandleHeight).coerceAtLeast(0.dp)
            val main = view == PlusView.Main
            Column(
                Modifier.fillMaxWidth()
                    .then(if (main) Modifier.heightIn(max = body) else Modifier.height(body))
                    .animateContentSize(if (EzerTheme.reduceMotion) snap() else tween(EzerMotion.PAGE_MS, easing = EzerMotion.Decelerate)),
            ) {
                when (view) {
                    PlusView.Main -> Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = PlusInset, vertical = 4.dp),
                    ) {
                        EzerCard {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp)) {
                                if (canAttach) {
                                    QuickButton(EzerIcons.PhotoCamera, AttachCopy.CAMERA, "plus-camera", attach.camera)
                                    QuickButton(EzerIcons.Photo, AttachCopy.ALBUM, "plus-album") { view = PlusView.Photos }
                                    QuickButton(EzerIcons.Paperclip, AttachCopy.FILES, "plus-files", attach.files)
                                }
                                QuickButton(EzerIcons.Copy, S.chat.plusClipboard, "plus-clipboard", onPaste)
                            }
                            val recent = attach.recent.orEmpty()
                            if (canAttach && attach.access != PhotoAccess.None && recent.isNotEmpty()) {
                                PlusRecentRow(recent, selected, attach.toggle, onMore = { view = PlusView.Photos })
                            }
                        }
                        if (!canAttach) {
                            Text(
                                S.chat.plusNoAttach, Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 8.dp).testTag("plus-no-attach"),
                                style = EzerType.Caption, color = c.ink3,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        EzerCard {
                            var first = true
                            if (mainModel.available) {
                                ListRow(
                                    EzerIcons.Cube, S.chat.modelSwitch, null, first = true,
                                    onClick = onMainModel, modifier = Modifier.testTag("plus-model"),
                                    trailing = {
                                        val current = when {
                                            mainModel.override == null && !mainModel.fallback ->
                                                S.chat.modelChipFollow + (mainModel.label?.let { " · $it" } ?: "")
                                            else -> mainModel.label.orEmpty()
                                        }
                                        RowValue(current, if (mainModel.fallback) ValueTone.Warn else ValueTone.Plain)
                                        RowChevron()
                                    },
                                )
                                first = false
                                if (mainModel.efforts.isNotEmpty() || mainModel.effort != null) {
                                    ListRow(
                                        EzerIcons.Leaf, S.chat.thinkingSwitch, null,
                                        onClick = onThinking, modifier = Modifier.testTag("plus-thinking"),
                                        trailing = {
                                            RowValue(thinkingLevelText(mainModel))
                                            RowChevron()
                                        },
                                    )
                                }
                            }
                            if (approval.available) {
                                ListRow(
                                    EzerIcons.Shield, S.platform.approvalTitle, null, first = first, onClick = onApproval, modifier = Modifier.testTag("plus-approval"),
                                    trailing = {
                                        RowValue(approvalText(approval))
                                        RowChevron()
                                    },
                                )
                                first = false
                            }
                            onTeach?.let { teach ->
                                ListRow(EzerIcons.Hand, S.design.teachMenu, S.chat.plusSubTeach, first = first, onClick = teach, modifier = Modifier.testTag("plus-teach"))
                                first = false
                            }
                            ListRow(EzerIcons.Book, S.design.memorySkills, null, first = first, onClick = { view = PlusView.Skills }, modifier = Modifier.testTag("plus-skills"), trailing = { RowChevron() })
                            ListRow(
                                EzerIcons.Star, S.design.recommendationsTitle, null,
                                onClick = { view = PlusView.Tasks }, modifier = Modifier.testTag("plus-reuse"),
                                trailing = { RowChevron() },
                            )
                            attach.deviceFiles?.takeIf { canAttach }?.let { open ->
                                ListRow(EzerIcons.Folder, S.chat.deviceBrowserTitle, null, onClick = open, trailing = { RowChevron() })
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                    PlusView.Photos -> PlusPhotosPage(
                        access = attach.access,
                        recent = attach.recent,
                        selected = selected,
                        onToggle = attach.toggle,
                        onGrant = attach.grant,
                        onAlbum = attach.album,
                        onBack = { view = PlusView.Main },
                    )
                    PlusView.Skills -> PlusSkillsPage(
                        skills = skills,
                        onPick = onPickSkill,
                        onBack = { view = PlusView.Main },
                    )
                    PlusView.Tasks -> PlusReusePage(
                        tasks = tasks,
                        onPick = onPickTask,
                        onBack = { view = PlusView.Main },
                    )
                }
            }
        }
    }
}

/** A skill or a saved task: its own words can be long, so two lines of them are enough. */
@Composable
private fun PickRow(icon: ImageVector, title: String, text: String?, first: Boolean, onClick: () -> Unit) {
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = EzerTheme.dims.rowMin)
            .then(if (first) Modifier else Modifier.drawBehind { drawLine(c.hair, Offset(50.dp.toPx(), 0f), Offset(size.width, 0f), strokeWidth = 0.5.dp.toPx()) })
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = EzerTheme.rowInset, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = c.ink2)
        Column(Modifier.weight(1f)) {
            Text(title, style = EzerType.Body, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!text.isNullOrEmpty()) Text(text, style = EzerType.Caption, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SheetHead(title: String, onBack: () -> Unit, trailing: (@Composable RowScope.() -> Unit)? = null) {
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 6.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            DirectionalIcon(EzerIcons.Back, S.design.back, Modifier.size(16.dp), tint = c.ink)
        }
        Text(title, Modifier.weight(1f), style = EzerType.Label, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing?.invoke(this)
    }
}

@Composable
private fun SheetLink(text: String, onClick: () -> Unit) {
    Text(
        text,
        Modifier.clip(EzerShapes.Tile).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 6.dp, vertical = 4.dp),
        style = EzerType.Hint, color = EzerTheme.colors.accent,
    )
}

@Composable
internal fun PlusRecentRow(
    recent: List<PendingAttachment>,
    selected: List<PendingAttachment>,
    onToggle: (PendingAttachment) -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    onPreview: ((PendingAttachment) -> Unit)? = null,
) {
    val preview = onPreview ?: rememberPhotoPreview()
    Row(
        modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        recent.take(4).forEach { p ->
            Box(Modifier.weight(1f)) {
                RecentCell(p, AttachTray.order(selected, p.uri), onClick = { onToggle(p) }, onPreview = { preview(p) })
            }
        }
        MorePhotosTile(onMore)
    }
}

@Composable
private fun RowScope.MorePhotosTile(onClick: () -> Unit) {
    val c = EzerTheme.colors
    Box(
        Modifier.weight(1f).aspectRatio(1f).clip(EzerShapes.Tile).background(c.fill)
            .clickable(role = Role.Button, onClick = onClick).testTag("plus-more-photos"),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Icon(EzerIcons.Photos, null, Modifier.weight(1f, fill = false).size(22.dp), tint = c.ink2)
            Text(
                AttachCopy.MORE, Modifier.testTag("plus-more-photos-label"),
                style = EzerType.Caption, color = c.ink2, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun PlusPhotosPage(
    access: PhotoAccess,
    recent: List<PendingAttachment>?,
    selected: List<PendingAttachment>,
    onToggle: (PendingAttachment) -> Unit,
    onGrant: () -> Unit,
    onAlbum: () -> Unit,
    onBack: () -> Unit,
) {
    val c = EzerTheme.colors
    val preview = rememberPhotoPreview()
    Column(Modifier.fillMaxSize().padding(horizontal = PlusInset)) {
        SheetHead(
            title = if (access == PhotoAccess.Partial) AttachCopy.RECENT_PARTIAL else AttachCopy.RECENT,
            onBack = onBack,
            trailing = {
                if (access == PhotoAccess.Partial) SheetLink(AttachCopy.CHANGE, onGrant)
                SheetLink(AttachCopy.ALL, onAlbum)
            },
        )
        when {
            access == PhotoAccess.None -> Column(
                Modifier.fillMaxSize().padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            ) {
                Text(AttachCopy.NEED_ACCESS, style = EzerType.Caption, color = c.ink2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                EzerButton(AttachCopy.GRANT, onGrant, kind = ButtonKind.Primary, size = ButtonSize.Medium)
                Text(AttachCopy.GRANT_HINT, style = EzerType.Hint, color = c.ink3, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            recent == null -> Box(Modifier.fillMaxSize())
            recent.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(AttachCopy.NO_PHOTOS, style = EzerType.Caption, color = c.ink3)
            }
            else -> LazyVerticalGrid(
                GridCells.Fixed(4),
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(top = 2.dp, bottom = 12.dp),
            ) {
                items(recent, key = { it.uri }) { p ->
                    RecentCell(p, AttachTray.order(selected, p.uri), onClick = { onToggle(p) }, onPreview = { preview(p) })
                }
            }
        }
    }
}

@Composable
private fun PlusSkillsPage(skills: List<PlusSkill>?, onPick: (PlusSkill) -> Unit, onBack: () -> Unit) {
    val c = EzerTheme.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = PlusInset)) {
        SheetHead(title = S.design.memorySkills, onBack = onBack)
        when {
            skills == null -> Box(Modifier.fillMaxWidth())
            skills.isEmpty() -> Text(
                S.chat.plusSkillsEmpty,
                Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 20.dp),
                style = EzerType.Caption, color = c.ink3,
            )
            else -> EzerCard {
                skills.forEachIndexed { i, skill ->
                    PickRow(EzerIcons.Book, skill.display, skill.description, first = i == 0, onClick = { onPick(skill) })
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PlusReusePage(
    tasks: List<RecommendedTask>,
    onPick: (RecommendedTask) -> Unit,
    onBack: () -> Unit,
) {
    val c = EzerTheme.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = PlusInset)) {
        SheetHead(title = S.design.recommendationsTitle, onBack = onBack)
        if (tasks.isEmpty()) {
            Text(
                S.design.recommendationsEmpty,
                Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 12.dp),
                style = EzerType.Caption, color = c.ink3,
            )
        } else {
            EzerCard {
                tasks.forEachIndexed { i, task ->
                    PickRow(EzerIcons.Star, task.title, com.shlok.ezer.i18n.TaskUiCopy.promptPreview(task.prompt), first = i == 0, onClick = { onPick(task) })
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun RowScope.QuickButton(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    val c = EzerTheme.colors
    Column(
        Modifier.weight(1f).clip(EzerShapes.Tile).clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp).testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(26.dp), tint = c.ink)
        Text(label, style = EzerType.Caption, color = c.ink2, maxLines = 1)
    }
}

private fun loadSkills(context: Context): List<PlusSkill> {
    val files = (context.applicationContext as? com.shlok.ezer.contracts.TaskMemoryAccess.Owner)?.taskMemoryAccess?.skills() ?: return emptyList()
    return files.list()
        .filter { it.status != SkillStatus.suspended }
        .map { s ->
            val meta = FrontMatter.parse(s.markdown).first
            PlusSkill(
                name = s.name,
                display = (meta["display"] as? String)?.takeIf { it.isNotBlank() } ?: s.name,
                description = (meta["description"] as? String).orEmpty(),
            )
        }
}
