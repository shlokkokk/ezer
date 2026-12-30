package com.shlok.ezer.browser.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.browser.BrowserTab
import com.shlok.ezer.browser.CustomSearchEngine
import com.shlok.ezer.browser.FavoriteSite
import com.shlok.ezer.browser.PageBookmark
import com.shlok.ezer.browser.RecentItem
import com.shlok.ezer.browser.SearchEngine
import com.shlok.ezer.browser.SearchEngineSpec
import com.shlok.ezer.browser.SiteFace
import com.shlok.ezer.browser.StartPageModel
import com.shlok.ezer.browser.Suggestion
import com.shlok.ezer.core.cap.web.WebUrlPolicy
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.browser
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.ui.components.BarIconButton
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.TopBar
import com.shlok.ezer.ui.components.fieldBox
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.components.nameWhenEmpty
import com.shlok.ezer.ui.components.pressScale
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSpace
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

val BROWSER_SEARCH_HINT: String get() = S.browser.searchHint
val BROWSER_LOGIN_LEGEND: String get() = S.browser.loginLegend
val BROWSER_ADD_HINT: String get() = S.browser.addHint
private const val MAX_BOOKMARKS = 5

@Composable
fun BrowserStart(
    sites: List<FavoriteSite>,
    recent: List<RecentItem>,
    face: (String) -> SiteFace,
    onBack: () -> Unit,
    onSubmit: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenSite: (FavoriteSite) -> Unit,
    onRemoveSite: (FavoriteSite) -> Unit,
    onAddHint: () -> Unit,
    onClearRecent: () -> Unit = {},
    bookmarks: List<PageBookmark> = emptyList(),
    onOpenBookmark: (PageBookmark) -> Unit = {},
    onShowBookmarks: () -> Unit = {},
    onDownloads: () -> Unit = {},
    tabsCount: Int = 0,
    tabs: List<BrowserTab> = emptyList(),
    onTabs: () -> Unit = {},
    onMenu: () -> Unit = {},
    onHistory: () -> Unit = {},
    engine: SearchEngineSpec = SearchEngine.Bing,
    custom: List<CustomSearchEngine> = emptyList(),
    onPickEngine: (SearchEngineSpec) -> Unit = {},
    onAddEngine: (CustomSearchEngine) -> Unit = {},
    onRemoveEngine: (CustomSearchEngine) -> Unit = {},
    now: Long = System.currentTimeMillis(),
) {
    val c = EzerTheme.colors
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    var pickingEngine by rememberSaveable { mutableStateOf(false) }
    var addingEngine by rememberSaveable { mutableStateOf(false) }
    var showBookmarks by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = editing || pickingEngine || query.isNotEmpty()) {
        if (editing) editing = false else if (query.isNotEmpty()) query = "" else pickingEngine = false
    }
    Column(Modifier.fillMaxSize()) {
        if (editing) {
            TopBar(S.browser.editFavorites, right = {
                Text(
                    S.device.done, Modifier.clip(EzerShapes.Pill).clickable(role = Role.Button) { editing = false }.heightIn(min = 48.dp).wrapContentHeight().padding(horizontal = 12.dp),
                    style = EzerType.BodyStrong, color = c.ink,
                )
            })
        } else {
            TopBar(S.design.drawerBrowser, EzerIcons.Back, onBack, S.design.back, right = {
                BarIconButton(EzerIcons.Download, S.browser.downloads, onDownloads)
                BarIconButton(EzerIcons.More, S.design.more, onMenu, badge = tabsCount > 0)
            })
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = EzerTheme.rowInset),
        ) {
            if (editing) {
                SectionHeader(S.browser.tapX)
                SiteGrid(sites, face, editing = true, onOpen = {}, onRemove = onRemoveSite, onEdit = {}, onAdd = null)
                Legend(S.browser.longPress, dot = false)
            } else {
                Spacer(Modifier.height(EzerSpace.S20))
                BigSearchField(query, { query = it }, onGo = {
                    if (query.isNotBlank()) {
                        val q = query
                        query = ""
                        onSubmit(q)
                    }
                }) { go ->
                    EngineSwitch(
                        engine, custom, pickingEngine, onOpen = { pickingEngine = it },
                        onPick = { pickingEngine = false; onPickEngine(it) }, onAdd = { addingEngine = true }, onRemove = onRemoveEngine, end = go,
                    )
                }
                if (query.isBlank()) {
                    if (tabs.isNotEmpty()) OpenTabs(tabs, face, onTabs)
                    SectionHeader(S.browser.favorites, if (sites.isEmpty()) null else S.browser.edit) { editing = true }
                    SiteGrid(sites, face, editing = false, onOpen = onOpenSite, onRemove = {}, onEdit = { editing = true }, onAdd = onAddHint)
                    if (sites.any { it.loggedIn }) Legend(BROWSER_LOGIN_LEGEND, dot = true)
                    Spacer(Modifier.height(EzerSpace.S24))
                    SegmentedControl(listOf(S.browser.recentSource, S.browser.bookmarks), if (showBookmarks) 1 else 0, { showBookmarks = it == 1 })
                    Spacer(Modifier.height(10.dp))
                    if (showBookmarks) BookmarkCard(bookmarks, face, onOpenBookmark, onShowBookmarks)
                    else RecentCard(recent, face, now, onOpenUrl, onHistory)
                } else {
                    val suggestions = remember(query, recent, engine) { StartPageModel.suggestions(query, recent, engine) }
                    SuggestionCard(suggestions, face) { s ->
                        query = ""
                        onOpenUrl(s.url)
                    }
                    Caption(S.browser.typingNote(engine = engine.displayName))
                }
            }
            Spacer(Modifier.height(EzerSpace.S24))
        }
        if (addingEngine) {
            CustomEngineDialog(
                onSave = { addingEngine = false; pickingEngine = false; onAddEngine(it) },
                onDismiss = { addingEngine = false },
            )
        }
    }
}

/** What to look for, and below it who looks for it and the button that starts it: one box, like the one of the chat. */
@Composable
private fun BigSearchField(value: String, onChange: (String) -> Unit, onGo: () -> Unit, engine: @Composable (go: @Composable () -> Unit) -> Unit) {
    val c = EzerTheme.colors
    Column(Modifier.fillMaxWidth().keepsKeyboard().fieldBox().padding(8.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(BROWSER_SEARCH_HINT, style = BigText, color = c.ink3)
                BasicTextField(
                    value, onChange,
                    Modifier.fillMaxWidth().testTag("browser-search").nameWhenEmpty(value, BROWSER_SEARCH_HINT),
                    singleLine = true,
                    textStyle = BigText.copy(color = c.ink, textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                    cursorBrush = SolidColor(c.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onGo = { onGo() }),
                )
            }
            if (value.isNotEmpty()) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = S.browser.clearInput, role = Role.Button) { onChange("") },
                    contentAlignment = Alignment.Center,
                ) { Icon(EzerIcons.Close, S.browser.clearInput, Modifier.size(16.dp), tint = c.ink2) }
            }
        }
        engine {
            val ready = value.isNotBlank()
            val ground by animateColorAsState(if (ready) c.ink else c.surface, EzerMotion.switch(EzerTheme.reduceMotion), label = "go-ground")
            Box(
                Modifier.size(48.dp).pressScale(ready).clip(CircleShape).background(ground)
                    .clickable(enabled = ready, onClickLabel = S.browser.go, role = Role.Button, onClick = onGo).testTag("browser-go"),
                contentAlignment = Alignment.Center,
            ) { Icon(EzerIcons.Search, S.browser.go, Modifier.size(22.dp), tint = if (ready) c.surface else c.ink3) }
        }
    }
}

private val BigText = EzerType.Title.copy(fontWeight = FontWeight.Normal)

@Composable
private fun Caption(text: String) {
    Text(
        text, Modifier.fillMaxWidth().padding(top = 8.dp), style = EzerType.Hint, color = EzerTheme.colors.ink3, textAlign = TextAlign.Center,
    )
}

@Composable
private fun SectionHeader(title: String, action: String? = null, onAction: () -> Unit = {}) {
    val c = EzerTheme.colors
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = EzerType.Label, color = c.ink2)
        if (action != null) {
            Text(
                action, Modifier.clip(EzerShapes.Pill).clickable(role = Role.Button, onClick = onAction).sizeIn(minWidth = 48.dp, minHeight = 48.dp).wrapContentHeight().padding(horizontal = 12.dp),
                style = EzerType.BodyStrong, color = c.accent, textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun Legend(text: String, dot: Boolean) {
    val c = EzerTheme.colors
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (dot) Box(Modifier.size(9.dp).background(c.ok, CircleShape))
        Text(text, style = EzerType.Hint, color = c.ink3)
    }
}

@Composable
private fun SiteGrid(
    sites: List<FavoriteSite>,
    face: (String) -> SiteFace,
    editing: Boolean,
    onOpen: (FavoriteSite) -> Unit,
    onRemove: (FavoriteSite) -> Unit,
    onEdit: () -> Unit,
    onAdd: (() -> Unit)?,
) {
    val cells: List<FavoriteSite?> = sites + if (onAdd != null) listOf(null) else emptyList()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // As many as fit with room for a name, so a wide window shows more and large text fewer.
        val columns = (maxWidth / (CellWidth * LocalDensity.current.fontScale.coerceAtMost(1.6f))).toInt().coerceIn(2, 10)
        Column(Modifier.fillMaxWidth().testTag("browser-sites"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            cells.chunked(columns).forEachIndexed { row, chunk ->
                Row(Modifier.fillMaxWidth()) {
                    chunk.forEachIndexed { col, site ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                            if (site == null) AddCell(onAdd!!)
                            else SiteCell(site, face(site.host), editing, (row * columns + col) % 2 == 0, { onOpen(site) }, { onRemove(site) }, onEdit)
                        }
                    }
                    repeat(columns - chunk.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private val CellWidth = 78.dp

/** The pages left open, their sites lying over each other. It leads to all of them. */
@Composable
private fun OpenTabs(tabs: List<BrowserTab>, face: (String) -> SiteFace, onClick: () -> Unit) {
    val c = EzerTheme.colors
    Row(
        Modifier.padding(top = 16.dp).fillMaxWidth().clip(EzerShapes.Card).background(c.accentSoft)
            .clickable(role = Role.Button, onClick = onClick).testTag("browser-open-tabs").heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val hosts = tabs.mapNotNull { it.host }.distinct().take(3)
        if (hosts.isEmpty()) SearchMini(EzerIcons.Globe)
        else Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
            for (host in hosts) Box(Modifier.background(c.bg, MiniShape).padding(1.5.dp)) { SiteTile(face(host), 28.dp, MiniShape, InitialSmall) }
        }
        Column(Modifier.weight(1f)) {
            Text(S.browser.openTabs(count = tabs.size), style = EzerType.BodyStrong, color = c.ink)
            Text((tabs.firstOrNull { it.active } ?: tabs.last()).title.ifBlank { S.browser.newTab }, style = EzerType.Caption, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(EzerIcons.Chevron, null, Modifier.size(18.dp), tint = c.ink2)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SiteCell(
    site: FavoriteSite,
    face: SiteFace,
    editing: Boolean,
    even: Boolean,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    onEdit: () -> Unit,
) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val angle = if (editing && !reduce) {
        rememberInfiniteTransition(label = "wiggle").animateFloat(
            -WIGGLE_DEG, WIGGLE_DEG, infiniteRepeatable(tween(WIGGLE_MS), RepeatMode.Reverse), label = "wiggle-angle",
        )
    } else null
    Column(
        Modifier.graphicsLayer { rotationZ = (angle?.value ?: 0f) * (if (even) 1 else -1) }
            .clip(EzerShapes.Chip)
            .combinedClickable(
                onClickLabel = if (editing) null else S.browser.openSite(site = face.name),
                onLongClickLabel = if (editing) null else S.browser.editFavorites,
                onClick = { if (!editing) onOpen() },
                onLongClick = { if (!editing) onEdit() },
            )
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box {
            SiteTile(face, 56.dp, TileShape, InitialLarge)
            if (site.loggedIn) {
                Box(
                    Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(15.dp)
                        .background(c.bg, CircleShape).padding(2.5.dp).background(c.ok, CircleShape).testTag("browser-site-logged-in"),
                )
            }
            if (editing) {
                Box(
                    Modifier.align(Alignment.TopStart).offset((-14).dp, (-14).dp).size(48.dp).clip(CircleShape)
                        .clickable(onClickLabel = S.browser.removeSite(site = face.name), role = Role.Button, onClick = onRemove)
                        .testTag("browser-site-remove"),
                    contentAlignment = Alignment.Center,
                ) { Icon(EzerIcons.Close, S.browser.removeSite(site = face.name), Modifier.background(c.ink, CircleShape).padding(6.dp).size(12.dp), tint = c.bg) }
            }
        }
        Text(face.name, style = EzerType.Hint, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun AddCell(onAdd: () -> Unit) {
    val c = EzerTheme.colors
    Column(
        Modifier.clip(EzerShapes.Chip).clickable(onClickLabel = S.browser.addFavorite, role = Role.Button, onClick = onAdd)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(56.dp).border(1.dp, c.edge, TileShape), contentAlignment = Alignment.Center) {
            Icon(EzerIcons.Plus, null, Modifier.size(24.dp), tint = c.ink2)
        }
        Text(S.design.add, style = EzerType.Hint, color = c.ink2, maxLines = 1)
    }
}

@Composable
private fun RecentCard(recent: List<RecentItem>, face: (String) -> SiteFace, now: Long, onOpen: (String) -> Unit, onAll: () -> Unit) {
    val c = EzerTheme.colors
    GroupCard {
        if (recent.isEmpty()) {
            Text(S.browser.noRecent, Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 16.dp), style = EzerType.Body, color = c.ink3)
        }
        recent.forEachIndexed { i, r ->
            if (i > 0) Hairline(start = 56.dp)
            SmallRow(
                r.title, r.subtitle, onClick = { onOpen(r.url) },
                lead = { if (r.search || r.host == null) SearchMini() else SiteTile(face(r.host), 28.dp, MiniShape, InitialSmall) },
                trailing = { Text(StartPageModel.relativeTime(r.openedAtMs, now), style = EzerType.Hint, color = c.ink3, maxLines = 1) },
            )
        }
        if (recent.isNotEmpty()) AllRow(onAll)
    }
}

@Composable
private fun BookmarkCard(bookmarks: List<PageBookmark>, face: (String) -> SiteFace, onOpen: (PageBookmark) -> Unit, onAll: () -> Unit) {
    val c = EzerTheme.colors
    GroupCard {
        if (bookmarks.isEmpty()) {
            Text(S.browser.bookmarkEmpty, Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 16.dp), style = EzerType.Body, color = c.ink3)
        }
        bookmarks.take(MAX_BOOKMARKS).forEachIndexed { i, b ->
            if (i > 0) Hairline(start = 56.dp)
            val host = WebUrlPolicy.host(b.url)
            val site = host?.let { face(it).name } ?: b.url
            SmallRow(
                b.title.ifBlank { site }, host ?: b.url, onClick = { onOpen(b) },
                lead = { if (host != null) SiteTile(face(host), 28.dp, MiniShape, InitialSmall) else SearchMini(EzerIcons.Bookmark) },
            )
        }
        if (bookmarks.isNotEmpty()) AllRow(onAll)
    }
}

@Composable
private fun AllRow(onClick: () -> Unit) {
    val c = EzerTheme.colors
    Hairline(start = EzerTheme.rowInset)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = EzerTheme.rowInset),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(S.browser.all, style = EzerType.BodyStrong, color = c.accent)
        Icon(EzerIcons.Chevron, null, Modifier.size(18.dp), tint = c.ink3)
    }
}

@Composable
private fun SuggestionCard(list: List<Suggestion>, face: (String) -> SiteFace, onPick: (Suggestion) -> Unit) {
    if (list.isEmpty()) return
    GroupCard(Modifier.padding(top = 8.dp).testTag("browser-suggestions")) {
        list.forEachIndexed { i, s ->
            if (i > 0) Hairline(start = 56.dp)
            SmallRow(
                s.title, s.subtitle, onClick = { onPick(s) },
                lead = {
                    when {
                        s.search -> SearchMini()
                        s.host != null -> SiteTile(face(s.host), 28.dp, MiniShape, InitialSmall)
                        else -> SearchMini(EzerIcons.Globe)
                    }
                },
            )
        }
    }
}

@Composable
internal fun SmallRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    lead: @Composable () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    val c = EzerTheme.colors
    // Large letters need the whole width for the title.
    val below = LocalDensity.current.fontScale >= 1.3f
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = EzerTheme.rowInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        lead()
        Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
            Text(title, style = EzerType.Body, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, Modifier.padding(top = 2.dp), style = EzerType.Caption, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (below) Row { trailing() }
        }
        if (!below) trailing()
    }
}

@Composable
internal fun SearchMini(icon: ImageVector = EzerIcons.Search) {
    val c = EzerTheme.colors
    Box(Modifier.size(28.dp).background(c.neutralSoft, MiniShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(16.dp), tint = c.ink2)
    }
}

private val TileShape = EzerShapes.Card
private val InitialLarge = EzerType.Title.copy(fontWeight = FontWeight.Bold)
private const val WIGGLE_DEG = 1.5f
private const val WIGGLE_MS = 250
