package com.shlok.ezer.chat.ui

import com.shlok.ezer.contracts.MiniAppsAccess
import androidx.core.content.ContextCompat
import android.app.Activity
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.shlok.ezer.core.agent.GeneratedPhoto
import com.shlok.ezer.ui.components.cardSurface
import com.shlok.ezer.ui.components.PermissionDenial
import com.shlok.ezer.ui.components.appDetailsIntent
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerColors
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerShapes
import kotlinx.coroutines.launch
import com.shlok.ezer.core.engine.miniapp.MiniAppPackage
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat

object AttachCopy {
    val ADD: String get() = S.chat.attachAdd
    val CAMERA: String get() = S.chat.attachCamera
    val ALBUM: String get() = S.chat.attachAlbum
    val FILES: String get() = S.chat.attachFiles
    val RECENT: String get() = S.chat.attachRecent
    val RECENT_PARTIAL: String get() = S.chat.attachRecentPartial
    val ALL: String get() = S.chat.attachAll
    val MORE: String get() = S.chat.attachMore
    val CHANGE: String get() = S.chat.attachChange
    val NO_PHOTOS: String get() = S.chat.attachNoPhotos
    val NEED_ACCESS: String get() = S.chat.attachNeedAccess
    val GRANT: String get() = S.chat.attachGrant
    val GRANT_HINT: String get() = S.chat.attachGrantHint
    val FULL: String get() = S.chat.attachFull(most = AttachTray.LIMIT)
    val NO_CAMERA: String get() = S.chat.attachNoCamera
    val CAMERA_DENIED: String get() = S.chat.attachCameraDenied
    val GONE: String get() = S.chat.attachGone
    val IMPORTING: String get() = S.chat.attachImporting

    fun remove(name: String) = S.chat.attachRemove(file = name)
    fun overLimit(n: Int) = S.chat.attachOverLimit(most = AttachTray.LIMIT, extra = n)
}

internal class AttachLaunchers(
    val camera: () -> Unit,
    val album: () -> Unit,
    val files: () -> Unit,
    val deviceFiles: (() -> Unit)?,
    val access: PhotoAccess,
    val recent: List<PendingAttachment>?,
    val grant: () -> Unit,
    val toggle: (PendingAttachment) -> Unit,
)

private val CameraDenial = PermissionDenial("attach", "camera_denied", Manifest.permission.CAMERA)

@Composable
internal fun rememberAttachLaunchers(
    onPicked: (List<String>) -> Unit,
    onToggle: (PendingAttachment) -> Boolean,
    onFull: () -> Unit,
    onDeviceFiles: (() -> Unit)? = null,
): AttachLaunchers {
    val context = LocalContext.current
    var access by remember { mutableStateOf(RecentPhotos.access(context)) }
    var refresh by remember { mutableIntStateOf(0) }
    val recent by produceState<List<PendingAttachment>?>(null, access, refresh) {
        value = if (access == PhotoAccess.None) emptyList() else RecentPhotos.query(context)
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = RecentPhotos.access(context)
        RecentPhotos.denial.record(context, denied = access == PhotoAccess.None)
        refresh++
    }
    var resumedOnce by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        val now = RecentPhotos.access(context)
        if (now != access) access = now else if (resumedOnce) refresh++
        resumedOnce = true
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        if (access == PhotoAccess.None && !RecentPhotos.asked(context)) {
            RecentPhotos.markAsked(context)
            permissions.launch(RecentPhotos.permissions())
        }
    }
    var cameraUri by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri ?: return@rememberLauncherForActivityResult
        cameraUri = null
        if (ok) onPicked(listOf(uri)) else AttachFiles.discardCamera(context, Uri.parse(uri))
    }
    fun startCamera() {
        val uri = AttachFiles.newCameraUri(context)
        cameraUri = uri.toString()
        try {
            camera.launch(uri)
        } catch (e: ActivityNotFoundException) {
            cameraUri = null
            AttachFiles.discardCamera(context, uri)
            context.showNotice(AttachCopy.NO_CAMERA)
        } catch (e: SecurityException) {
            cameraUri = null
            AttachFiles.discardCamera(context, uri)
            context.showNotice(AttachCopy.NO_CAMERA)
        }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        CameraDenial.record(context, denied = !granted)
        if (granted) startCamera() else context.showNotice(AttachCopy.CAMERA_DENIED)
    }
    val album = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(AttachTray.LIMIT)) { uris ->
        onPicked(uris.map { it.toString() })
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        onPicked(uris.map { it.toString() })
    }
    val openAlbum = { album.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    return AttachLaunchers(
        camera = {
            when {
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED -> startCamera()
                CameraDenial.blocked(context) -> context.startActivity(appDetailsIntent(context))
                else -> cameraPermission.launch(Manifest.permission.CAMERA)
            }
        },
        album = openAlbum,
        files = { files.launch(arrayOf("*/*")) },
        deviceFiles = onDeviceFiles,
        access = access,
        recent = recent,
        grant = {
            RecentPhotos.markAsked(context)
            if (access == PhotoAccess.None && RecentPhotos.denial.blocked(context)) context.startActivity(appDetailsIntent(context))
            else permissions.launch(RecentPhotos.permissions())
        },
        toggle = { if (!onToggle(it)) onFull() },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RecentCell(photo: PendingAttachment, order: Int?, onClick: () -> Unit, onPreview: (() -> Unit)? = null) {
    val c = EzerTheme.colors
    val thumb = rememberAttachImage(AttachImage.Picked(photo.uri), RECENT_PX)
    val selectLabel = (if (order != null) S.chat.attachDeselect else S.chat.attachSelect)
    val previewLabel = S.chat.attachViewLarge
    val press = if (onPreview == null) {
        Modifier.clickable(onClickLabel = selectLabel, onClick = onClick)
    } else {
        Modifier.combinedClickable(onClickLabel = selectLabel, onLongClickLabel = previewLabel, onLongClick = onPreview, onClick = onClick)
    }
    Box(
        Modifier.testTag("recent-photo").aspectRatio(1f).clip(CellShape).background(c.fill)
            .semantics { selected = order != null }
            .then(press),
    ) {
        thumb?.let { Image(it, photo.name, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
        if (order != null) Box(Modifier.matchParentSize().background(c.accent.copy(alpha = 0.12f)).border(2.5.dp, c.accent, CellShape))
        Box(
            Modifier.align(Alignment.TopEnd).padding(5.dp).size(22.dp)
                .background(if (order != null) c.accent else Color.Black.copy(alpha = 0.18f), CircleShape)
                .border(1.5.dp, if (order != null) c.accent else Color.White, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (order != null) Text("$order", style = BadgeText, color = c.onAccent)
        }
    }
}

@Composable
internal fun rememberPhotoPreview(): (PendingAttachment) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(context, scope) {
        { photo ->
            scope.launch {
                if (!AttachFiles.openPending(context, photo.uri, photo.name)) {
                    context.showNotice(AttachCopy.GONE)
                }
            }
        }
    }
}

@Composable
internal fun PendingTray(
    items: List<PendingAttachment>,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpen: ((PendingAttachment) -> Unit)? = null,
) {
    val c = EzerTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Row(
        modifier.fillMaxWidth().testTag("attach-tray").horizontalScroll(rememberScrollState()).padding(start = 4.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (a in items) {
            val conversationId = a.workspaceConversationId
            val path = a.workspacePath
            val workspaceImage = if (conversationId != null && path != null) AttachImage.Sent(conversationId, path) else null
            val openModifier = Modifier.clickable(
                role = if (a.photo) Role.Image else Role.Button,
                onClickLabel = (if (a.photo) S.chat.attachViewLarge else S.chat.open),
            ) {
                if (onOpen != null) {
                    onOpen(a)
                } else {
                    scope.launch {
                        val opened = if (workspaceImage != null) {
                            AttachFiles.openSent(context, workspaceImage.conversationId, workspaceImage.path)
                        } else {
                            AttachFiles.openPending(context, a.uri, a.name)
                        }
                        if (!opened) context.showNotice(AttachCopy.GONE)
                    }
                }
            }
            Box {
                if (a.photo) {
                    val thumb = rememberAttachImage(workspaceImage ?: AttachImage.Picked(a.uri), TRAY_PX)
                    Box(Modifier.testTag("tray-photo").size(58.dp).clip(ChipShape).background(c.fill).then(openModifier)) {
                        thumb?.let { Image(it, a.name, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
                    }
                } else {
                    Row(
                        Modifier.testTag("tray-file").height(58.dp).widthIn(max = 200.dp).cardSurface(c, ChipShape)
                            .clip(ChipShape).then(openModifier).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TypeBadge(a.name, Modifier.size(28.dp, 34.dp), small = true)
                        Column(Modifier.widthIn(max = 130.dp)) {
                            Text(a.name, style = ChipName, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(ChatViewModel.sizeLabel(a.size), style = ChipMeta, color = c.ink3, maxLines = 1)
                        }
                    }
                }
                Box(
                    Modifier.align(Alignment.TopEnd).offset(6.dp, (-6).dp).size(20.dp).clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.65f))
                        .clickable(role = Role.Button, onClickLabel = AttachCopy.remove(a.name)) { onRemove(a.uri) }
                        .semantics { contentDescription = AttachCopy.remove(a.name) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(EzerIcons.Close, null, Modifier.size(12.dp), tint = Color.White)
                }
            }
        }
    }
}

@Composable
internal fun SentAttachments(parsed: AttachmentMessage.Parsed, conversationId: String?, maxWidth: Dp, onOpen: (AttachmentMessage.Item) -> Unit) {
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (parsed.photos.isNotEmpty()) SentPhotos(parsed.photos, conversationId, maxWidth, onOpen)
        for (f in parsed.files) {
            SentFileCard(f, maxWidth) { onOpen(f) }
            if (conversationId != null && f.name.endsWith(".ezerapp", ignoreCase = true)) ImportMiniApp(conversationId, f)
        }
    }
}

@Composable
private fun ImportMiniApp(conversationId: String, f: AttachmentMessage.Item) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    EzerButton(
        S.chat.miniappImportCard,
        {
            busy = true
            scope.launch {
                val bytes = AttachFiles.readSent(context, conversationId, f.path, MiniAppPackage.MAX_BYTES)
                busy = false
                if (bytes == null) {
                    context.showNotice(S.chat.miniappImportCardFailed)
                    return@launch
                }
                MiniAppsAccess.of(context).openImport(context, bytes)
            }
        },
        Modifier.testTag("sent-file-import-miniapp"),
        kind = ButtonKind.Secondary,
        size = ButtonSize.Small,
        enabled = !busy,
    )
}

@Composable
internal fun OutputRefs(answer: String, conversationId: String?, onOpen: (AttachmentMessage.Item) -> Unit) {
    val parsed = remember(answer) { outputRefsParsed(answer) }
    if (!parsed.hasAttachments) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (parsed.photos.isNotEmpty()) SentPhotos(parsed.photos, conversationId, OutputRefMaxWidth, onOpen)
        for (f in parsed.files) SentFileCard(f, OutputRefMaxWidth) { onOpen(f) }
    }
}

private val OutputRefMaxWidth = 320.dp

@Composable
private fun SentPhotos(photos: List<AttachmentMessage.Item>, conversationId: String?, maxWidth: Dp, onOpen: (AttachmentMessage.Item) -> Unit) {
    val c = EzerTheme.colors
    val cols = PhotoGrid.columns(photos.size)
    if (cols == 1) {
        val p = photos.single()
        val thumb = conversationId?.let { rememberAttachImage(AttachImage.Sent(it, p.path), SINGLE_PX) }
        val ratio = thumb?.let { (it.width.toFloat() / it.height.coerceAtLeast(1)).coerceIn(0.56f, 1.8f) } ?: 0.75f
        Box(
            Modifier.testTag("sent-photo").width(minOf(SingleWidth, maxWidth)).aspectRatio(ratio).clip(GridPhotoShape).background(c.fill)
                .clickable(role = Role.Image, onClickLabel = S.chat.attachViewLarge) { onOpen(p) },
        ) {
            thumb?.let { Image(it, p.name, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
        }
        return
    }
    val gap = 4.dp
    val cell = minOf(if (cols == 2) 118.dp else 96.dp, (maxWidth - gap * (cols - 1)) / cols)
    val px = with(LocalDensity.current) { cell.roundToPx() }.coerceAtLeast(64)
    Column(Modifier.clip(GridPhotoShape), verticalArrangement = Arrangement.spacedBy(gap)) {
        photos.chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { p ->
                    val thumb = conversationId?.let { rememberAttachImage(AttachImage.Sent(it, p.path), px) }
                    Box(
                        Modifier.testTag("sent-photo").size(cell).background(c.fill)
                            .clickable(role = Role.Image, onClickLabel = S.chat.attachViewLarge) { onOpen(p) },
                    ) {
                        thumb?.let { Image(it, p.name, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun GeneratedPhotos(photos: List<GeneratedPhoto>, conversationId: String?, maxWidth: Dp) {
    if (conversationId == null || photos.isEmpty()) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = EzerTheme.colors
    val cols = PhotoGrid.columns(photos.size)
    val gap = 4.dp
    val cell = minOf(if (cols == 1) SingleWidth else if (cols == 2) 118.dp else 96.dp, maxWidth)
    val px = with(LocalDensity.current) { cell.roundToPx() }.coerceAtLeast(64)
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
        photos.chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { p ->
                    val thumb = rememberAttachImage(AttachImage.Sent(conversationId, p.path), px)
                    Box(
                        Modifier.testTag("generated-photo").size(cell).clip(GridPhotoShape).background(c.fill)
                            .clickable(role = Role.Image, onClickLabel = S.chat.attachViewLarge) {
                                scope.launch {
                                    if (!AttachFiles.openSent(context, conversationId, p.path)) {
                                        context.showNotice(AttachCopy.GONE)
                                    }
                                }
                            },
                    ) {
                        thumb?.let { Image(it, p.path.substringAfterLast('/'), Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SentFileCard(f: AttachmentMessage.Item, maxWidth: Dp, onClick: () -> Unit) {    val c = EzerTheme.colors
    Row(
        Modifier.testTag("sent-file").widthIn(min = minOf(220.dp, maxWidth), max = maxWidth).cardSurface(c, FileCardShape).clip(FileCardShape)
            .clickable(onClickLabel = S.chat.open, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TypeBadge(f.name, Modifier.size(38.dp, 44.dp), small = false)
        Column(Modifier.weight(1f, fill = false)) {
            Text(f.name, style = FileCardName, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(f.size, style = ChipMeta, color = c.ink3, maxLines = 1)
        }
    }
}

@Composable
private fun TypeBadge(name: String, modifier: Modifier, small: Boolean) {
    val shape = RoundedCornerShape(if (small) EzerRadius.Micro else EzerRadius.Tile)
    Box(modifier.background(badgeColor(FileBadge.kind(name), EzerTheme.colors), shape), contentAlignment = Alignment.Center) {
        Text(FileBadge.text(name), style = if (small) BadgeSmall else BadgeLarge, color = Color.White, maxLines = 1)
    }
}

private fun badgeColor(kind: FileBadge.Kind, c: EzerColors): Color = when (kind) {
    FileBadge.Kind.Pdf -> c.bad
    FileBadge.Kind.Sheet -> c.ok
    FileBadge.Kind.Doc -> c.accent
    FileBadge.Kind.Slides -> c.warnSolid
    FileBadge.Kind.Archive, FileBadge.Kind.Other -> NeutralBadge
}

private const val RECENT_PX = 256
private const val TRAY_PX = 180
private const val SINGLE_PX = 640

private val SingleWidth = 200.dp
private val NeutralBadge = Color(0xFF8E8E93)
private val CellShape = RoundedCornerShape(EzerRadius.BubbleTail)
private val ChipShape = EzerShapes.Chip
private val GridPhotoShape = EzerShapes.Button
private val FileCardShape = EzerShapes.Button
private val BadgeText = EzerType.Hint.copy(fontWeight = FontWeight.SemiBold)
private val BadgeSmall = EzerType.Micro.copy(fontWeight = FontWeight.Bold)
private val BadgeLarge = EzerType.Micro.copy(fontWeight = FontWeight.Bold)
private val ChipName = EzerType.Hint.copy(fontWeight = FontWeight.Medium)
private val ChipMeta = EzerType.Micro
private val FileCardName = EzerType.Body.copy(fontWeight = FontWeight.Medium)
