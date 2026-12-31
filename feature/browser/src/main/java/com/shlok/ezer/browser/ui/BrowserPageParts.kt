package com.shlok.ezer.browser.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.shlok.ezer.browser.AddressInput
import com.shlok.ezer.browser.BrowserPage
import com.shlok.ezer.browser.PageBookmark
import com.shlok.ezer.browser.SearchEngine
import com.shlok.ezer.browser.SearchEngineSpec
import com.shlok.ezer.browser.SiteFace
import com.shlok.ezer.core.engine.web.WebUrlPolicy
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.browser
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.ui.components.BarIconButton
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSheet
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.nameWhenEmpty
import com.shlok.ezer.ui.components.readable
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val BROWSER_DESKTOP_TAG: String get() = S.browser.desktop
val BROWSER_LOGIN_DONE: String get() = S.browser.loginDone

internal val MiniShape = EzerShapes.Tile
internal val InitialSmall = EzerType.Caption.copy(fontWeight = FontWeight.Bold)

@Composable
fun SiteTile(face: SiteFace, plainSize: Dp, shape: Shape, initialStyle: TextStyle) {
    val size = plainSize * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    val c = EzerTheme.colors
    val icon = rememberSiteIcon(face)
    if (icon != null) {
        Box(Modifier.size(size).background(Color.White, shape).border(0.5.dp, c.edge, shape).clip(shape), contentAlignment = Alignment.Center) {
            Image(icon, null, Modifier.size(size * 0.62f))
        }
    } else {
        val own = Color(face.color)
        val ground = own.copy(alpha = 0.14f).compositeOver(c.surface)
        Box(Modifier.size(size).background(ground, shape), contentAlignment = Alignment.Center) {
            Text(face.initial, style = initialStyle, color = remember(own, ground, c.ink) { readable(own, ground, c.ink) }, maxLines = 1)
        }
    }
}

private object SiteIcons {
    val cache = LruCache<String, ImageBitmap>(64)
}

@Composable
private fun rememberSiteIcon(face: SiteFace): ImageBitmap? {
    val file = face.icon
    val key = file?.let { "${it.path}@${face.iconAtMs}" }
    val icon by produceState(key?.let { SiteIcons.cache.get(it) }, key) {
        if (file == null || key == null || value != null) return@produceState
        value = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }.getOrNull() }
            ?.also { SiteIcons.cache.put(key, it) }
    }
    return icon
}

@Composable
fun BrowserPageBar(
    page: BrowserPage,
    face: SiteFace?,
    onClose: () -> Unit,
    onSubmit: (String) -> Unit,
    onReload: () -> Unit,
    onStop: () -> Unit,
    engines: List<SearchEngineSpec> = SearchEngine.entries,
) {
    val c = EzerTheme.colors
    val focus = LocalFocusManager.current
    var editing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(c.bg).windowInsetsPadding(WindowInsets.statusBars)) {
        Row(
            Modifier.fillMaxWidth().height(EzerSize.TopBar).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (editing) {
                AddressEditor(page.url, Modifier.weight(1f).padding(start = 8.dp)) { input ->
                    editing = false
                    focus.clearFocus()
                    onSubmit(input)
                }
                Text(
                    S.design.cancel, Modifier.clip(EzerShapes.Pill).clickable(role = Role.Button) { editing = false; focus.clearFocus() }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    style = EzerType.Body, color = c.accent,
                )
            } else {
                BarIconButton(EzerIcons.Close, S.browser.closePage, onClose)
                AddressPill(page, face, engines, Modifier.weight(1f)) { editing = true }
                if (page.loading) BarIconButton(EzerIcons.Stop, S.taskEngine.chatStop, onStop)
                else BarIconButton(EzerIcons.Refresh, S.design.refresh, onReload)
            }
        }
        val progress = page.takeIf { it.loading }?.progress
        Box(Modifier.fillMaxWidth().height(2.dp)) {
            if (progress != null) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(5, 100) / 100f).background(c.accent).testTag("browser-progress"))
            }
        }
    }
}

@Composable
private fun AddressPill(page: BrowserPage, face: SiteFace?, engines: List<SearchEngineSpec>, modifier: Modifier, onClick: () -> Unit) {
    val c = EzerTheme.colors
    val query = AddressInput.searchQuery(page.url, engines)
    val shown = query ?: face?.name ?: page.url
    Row(
        modifier.heightIn(min = 44.dp).clip(EzerShapes.Pill).background(c.fill)
            .clickable(onClickLabel = S.browser.editUrl, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp).testTag("browser-address-pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        when {
            query != null -> Icon(EzerIcons.Search, null, Modifier.size(14.dp), tint = c.ink3)
            page.url.startsWith("https://") -> Icon(EzerIcons.Lock, S.browser.secure, Modifier.size(14.dp), tint = c.ink3)
        }
        Text(shown, Modifier.weight(1f, fill = false), style = EzerType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (page.desktop) {
            Text(
                BROWSER_DESKTOP_TAG, Modifier.background(c.warnSoft, RoundedCornerShape(EzerRadius.BubbleTail)).padding(horizontal = 6.dp, vertical = 1.dp),
                style = TagText, color = c.warn, maxLines = 1,
            )
        }
    }
}

private val TagText = EzerType.Micro.copy(fontWeight = FontWeight.SemiBold)

@Composable
private fun AddressEditor(url: String, modifier: Modifier, onGo: (String) -> Unit) {
    val c = EzerTheme.colors
    val focus = remember { FocusRequester() }
    var text by remember { mutableStateOf(TextFieldValue(url, TextRange(0, url.length))) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(
        modifier.heightIn(min = 44.dp).background(c.surface, EzerShapes.Pill).border(1.5.dp, c.accent, EzerShapes.Pill).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(EzerIcons.Lock, null, Modifier.size(14.dp), tint = c.ink3)
        BasicTextField(
            text, { text = it },
            Modifier.weight(1f).focusRequester(focus).testTag("browser-address").nameWhenEmpty(text.text, BROWSER_SEARCH_HINT),
            singleLine = true,
            textStyle = EzerType.Body.copy(color = c.ink, textDirection = androidx.compose.ui.text.style.TextDirection.Content),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { onGo(text.text) }),
        )
    }
}

@Composable
fun BrowserToolbar(
    page: BrowserPage,
    onBackPage: () -> Unit,
    onForward: () -> Unit,
    onHome: () -> Unit,
    onShare: () -> Unit,
    onMore: () -> Unit,
) {
    val c = EzerTheme.colors
    Column(Modifier.fillMaxWidth().background(c.bg).windowInsetsPadding(WindowInsets.navigationBars)) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
        Row(
            Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarIconButton(EzerIcons.Back, S.design.back, onBackPage, enabled = page.canBack)
            BarIconButton(EzerIcons.Forward, S.browser.forward, onForward, enabled = page.canForward)
            BarIconButton(EzerIcons.Home, S.browser.home, onHome)
            BarIconButton(EzerIcons.Share, S.design.share, onShare)
            BarIconButton(EzerIcons.More, S.design.more, onMore)
        }
    }
}

@Composable
fun LoginBanner(desktop: Boolean, onDone: () -> Unit) {
    val c = EzerTheme.colors
    val text = buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(S.browser.loginForEzer) }
        append(S.browser.loginForEzerSub(version = if (desktop) S.browser.desktop else S.browser.mobile))
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)
            .background(c.accentSoft, EzerShapes.Button).padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("browser-login-banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(text, Modifier.weight(1f), style = EzerType.Caption, color = c.ink)
        EzerButton(BROWSER_LOGIN_DONE, onDone, size = ButtonSize.Small)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserMoreSheet(
    face: SiteFace?,
    host: String?,
    favorite: Boolean,
    desktop: Boolean,
    onDismiss: () -> Unit,
    onReload: () -> Unit,
    onCopy: () -> Unit,
    onOpenOutside: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleDesktop: () -> Unit,
    bookmarked: Boolean = false,
    onToggleBookmark: () -> Unit = {},
    onDownloads: () -> Unit = {},
    onTabs: () -> Unit = {},
    tabsCount: Int = 0,
    onHistory: () -> Unit = {},
    onFind: () -> Unit = {},
    onClearData: () -> Unit = {},
) {
    val c = EzerTheme.colors
    EzerSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("browser-more")) {
            if (face != null && host != null) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SiteTile(face, 28.dp, MiniShape, InitialSmall)
                    Column(Modifier.weight(1f)) {
                        Text(face.name, style = EzerType.BodyStrong, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(host, style = EzerType.Caption, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            fun act(f: () -> Unit): () -> Unit = { onDismiss(); f() }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                QuickActions(
                    listOfNotNull(
                        QuickAction(EzerIcons.Bookmark, if (bookmarked) S.browser.bookmarkRemove else S.browser.bookmarkAdd, bookmarked, act(onToggleBookmark)),
                        if (host == null) null else QuickAction(EzerIcons.Star, if (favorite) S.browser.unfavorite else S.browser.favorite, favorite, act(onToggleFavorite)),
                        QuickAction(EzerIcons.Copy, S.browser.copyLink, false, act(onCopy)),
                        QuickAction(EzerIcons.Search, S.browser.find, false, act(onFind)),
                    ),
                )
                if (host != null) {
                    ListRow(
                        if (desktop) EzerIcons.Phone else EzerIcons.Desktop,
                        if (desktop) S.browser.toMobile else S.browser.toDesktop,
                        subtitle = if (desktop) S.browser.keepMobile else S.browser.keepDesktop,
                        first = true, onClick = act(onToggleDesktop),
                    )
                }
                ListRow(EzerIcons.External, S.browser.openOutside, first = host == null, onClick = act(onOpenOutside))
                ListRow(EzerIcons.Refresh, S.design.refresh, onClick = act(onReload))
                ListRow(
                    EzerIcons.Apps, S.browser.tabs, detail = tabsCount.takeIf { it > 0 }?.toString(),
                    onClick = act(onTabs),
                )
                ListRow(EzerIcons.Clock, S.browser.history, onClick = act(onHistory))
                ListRow(EzerIcons.Download, S.browser.downloads, onClick = act(onDownloads))
                ListRow(EzerIcons.Trash, S.browser.clearData, onClick = act(onClearData))
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

private class QuickAction(val icon: ImageVector, val label: String, val on: Boolean, val run: () -> Unit)

/** What is done with a page again and again, side by side above the rest. Large letters get two rows. */
@Composable
private fun QuickActions(actions: List<QuickAction>) {
    val c = EzerTheme.colors
    val columns = if (LocalDensity.current.fontScale >= 1.3f) 2 else actions.size
    Column(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (line in actions.chunked(columns)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (a in line) Column(
                Modifier.weight(1f).fillMaxHeight().clip(EzerShapes.Card).background(if (a.on) c.accentSoft else c.fill)
                    .clickable(role = Role.Button, onClick = a.run).padding(horizontal = 6.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(a.icon, null, Modifier.size(22.dp), tint = if (a.on) c.accent else c.ink)
                Text(a.label, style = EzerType.Hint, color = c.ink, textAlign = TextAlign.Center)
            }
            repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksSheet(
    bookmarks: List<PageBookmark>,
    face: (String) -> SiteFace,
    onDismiss: () -> Unit,
    onOpen: (PageBookmark) -> Unit,
    onRemove: (PageBookmark) -> Unit,
    onRename: (PageBookmark, String) -> Unit,
) {
    val c = EzerTheme.colors
    var editing by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<PageBookmark?>(null) }
    EzerSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("browser-bookmarks")) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(S.browser.bookmarks, Modifier.weight(1f), style = EzerType.Title, color = c.ink)
                if (bookmarks.isNotEmpty()) {
                    Text(
                        if (editing) S.device.done else S.browser.edit,
                        Modifier.clip(EzerShapes.Pill).clickable(role = Role.Button) { editing = !editing }.heightIn(min = 48.dp).wrapContentHeight().padding(horizontal = 12.dp),
                        style = EzerType.BodyStrong, color = c.accent,
                    )
                }
            }
            if (bookmarks.isEmpty()) {
                Text(
                    S.browser.bookmarkEmpty, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                    style = EzerType.Body, color = c.ink3,
                )
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                bookmarks.forEachIndexed { i, b ->
                    if (i > 0) Hairline(start = 56.dp)
                    val host = WebUrlPolicy.host(b.url)
                    val site = host?.let { face(it).name } ?: b.url
                    SmallRow(
                        b.title.ifBlank { site }, host ?: b.url,
                        onClick = { if (editing) renaming = b else onOpen(b) },
                        lead = {
                            if (host != null) SiteTile(face(host), 28.dp, MiniShape, InitialSmall)
                            else Box(Modifier.size(28.dp).background(c.neutralSoft, MiniShape), contentAlignment = Alignment.Center) {
                                Icon(EzerIcons.Bookmark, null, Modifier.size(15.dp), tint = c.ink3)
                            }
                        },
                        trailing = {
                            if (editing) {
                                CrossButton(S.browser.removeSite(site = b.title.ifBlank { site })) { onRemove(b) }
                            }
                        },
                    )
                }
            }
        }
    }
    renaming?.let { b ->
        RenameBookmarkDialog(
            bookmark = b,
            onSave = { title -> onRename(b, title); renaming = null },
            onDismiss = { renaming = null },
        )
    }
}

@Composable
private fun RenameBookmarkDialog(bookmark: PageBookmark, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var title by rememberSaveable(bookmark.url) { mutableStateOf(bookmark.title) }
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.browser.bookmarkRename) },
        text = {
            EzerTextField(title, { title = it }, singleLine = true, placeholder = { Text(S.browser.bookmarkName) })
        },
        confirmButton = {
            TextButton(onClick = { title.trim().takeIf { it.isNotEmpty() }?.let(onSave) }) { Text(S.design.save) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S.design.cancel) } },
    )
}
