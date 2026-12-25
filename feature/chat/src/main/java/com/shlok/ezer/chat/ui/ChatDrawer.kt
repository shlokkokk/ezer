package com.shlok.ezer.chat.ui

import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.theme.EzerSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import com.shlok.ezer.chat.DeleteBatch
import com.shlok.ezer.chat.Project
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import com.shlok.ezer.ui.theme.EzerMotion
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.chat.ConversationSearch
import com.shlok.ezer.settings.Prerequisites
import androidx.compose.ui.geometry.Rect
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.WordmarkWeight
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.chat

@Composable
internal fun ChatDrawer(
    check: Prerequisites.Check,
    sections: DrawerSections,
    /** The chats have been read and there are none, not even archived ones. */
    noChats: Boolean = false,
    
    reveal: (() -> Float)? = null,
    query: String = "",
    onQueryChange: (String) -> Unit = {},
    
    search: DrawerSearch? = null,
    
    canSearch: Boolean = false,
    
    searchFilter: SearchArchiveFilter = SearchArchiveFilter.All,
    onSearchFilterChange: (SearchArchiveFilter) -> Unit = {},
    onNew: () -> Unit,
    
    onPlans: () -> Unit = {},
    onMiniApps: () -> Unit = {},
    onFiles: () -> Unit = {},
    onElsewhere: (Elsewhere) -> Unit = {},
    onSavedTasks: () -> Unit = {},
    onBrowser: () -> Unit = {},
    onTeach: () -> Unit = {},
    onCalls: () -> Unit = {},
    
    onConnectAi: () -> Unit = {},
    onChannels: () -> Unit = {},
    onSettings: () -> Unit,
    onOpen: (DrawerConversation) -> Unit,
    onAbout: () -> Unit = {},
    
    onUpdate: (() -> Unit)? = null,
    
    onActions: (DrawerConversation, Rect) -> Unit = { _, _ -> },
    
    selecting: Boolean = false,
    selected: Set<String> = emptySet(),
    onExitSelect: () -> Unit = {},
    onToggleSelect: (DrawerConversation) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onDeleteSelected: () -> Unit = {},
    
    onUnarchiveSelected: () -> Unit = {},
    
    onArchiveSelected: () -> Unit = {},
    
    deleteBatch: DeleteBatch? = null,
    
    archiveBatch: ArchiveBatch? = null,
    
    archiveUndo: ArchiveUndo? = null,
    onUndoArchive: () -> Unit = {},
    
    archived: List<DrawerConversation> = emptyList(),
    
    archivedView: Boolean = false,
    onOpenArchive: () -> Unit = {},
    onExitArchive: () -> Unit = {},
    showProjectsSection: Boolean = false,
    collapsedProjects: Set<String> = emptySet(),
    onToggleProject: (String) -> Unit = {},
    onNewProject: () -> Unit = {},
    onNewInProject: (String) -> Unit = {},
    onProjectActions: (Project, Rect) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    containerColor: Color = EzerTheme.colors.bg,
    permanent: Boolean = false,
    open: Boolean = true,
    onShowScreen: (() -> Unit)? = null,
    onStop: (String) -> Unit = {},
    /** Null while a chat cannot be pulled away. */
    onSwipe: ((DrawerConversation, SwipeAct) -> Boolean)? = null,
) {
    val c = EzerTheme.colors
    val searchActive = canSearch && !archivedView && query.isNotBlank()
    val searchResults = search.takeIf { searchActive }
    val selectableIds = remember(sections, archived, archivedView, searchResults) {
        drawerSelectableIds(sections, archived, archivedView, searchResults)
    }
    val selectedCount = selected.count { it in selectableIds }
    val allSelected = selectableIds.isNotEmpty() && selectedCount == selectableIds.size
    var searchFocused by remember { mutableStateOf(false) }
    val searchMode = canSearch && !selecting && !archivedView && (searchFocused || query.isNotBlank())
    val focusManager = LocalFocusManager.current
    val barShown = !selecting && !archivedView
    var side by remember { mutableStateOf(DrawerReturn.side(open)) }
    LaunchedEffect(open) { if (!open) side = DrawerSide.Chats }
    BackHandler(open && !permanent && side == DrawerSide.Apps && barShown && !searchMode) { side = DrawerSide.Chats }
    Column(
        modifier.fillMaxHeight().then(if (permanent) Modifier else Modifier.widthIn(max = DrawerWidth)).fillMaxWidth()
            .background(containerColor)
            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.navigationBars))
            .testTag("drawer"),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = EzerSize.TopBar).padding(start = DrawerEdge, end = DrawerRowOuter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The names carry their own room for the finger, so their words still begin where the rows below do.
            if (barShown) Box(Modifier.weight(1f)) { DrawerSides(side, { side = it }, Modifier.offset(x = (-8).dp)) }
            else {
                Text(Strings.assistant, style = EzerType.Title.copy(fontSize = 20.sp, fontWeight = WordmarkWeight), color = c.ink)
                Spacer(Modifier.weight(1f))
            }
            if (selecting) HeaderAction(S.design.cancel, "drawer-select-cancel", c.ink2, onExitSelect)
            else {
                onUpdate?.let { UpdateButton(it); Spacer(Modifier.width(10.dp)) }
                NewChatButton(onClick = onNew)
            }
        }
        val entries = listOf(
            DrawerEntry("connect", EzerIcons.Link, S.design.mcpTitle, S.chat.dockConnect, S.chat.tileConnect, "drawer-connect-ai", onConnectAi),
            DrawerEntry("channels", EzerIcons.Chats, S.design.messagingChannelsTitle, S.chat.dockChannels, S.chat.tileChannels, "drawer-channels", onChannels),
            DrawerEntry("saved", EzerIcons.Star, S.design.recommendationsTitle, S.chat.dockSaved, S.chat.tileSaved, "drawer-saved-tasks", onSavedTasks),
            DrawerEntry("plans", EzerIcons.Clock, S.design.drawerPlans, S.chat.dockPlans, S.chat.tilePlans, "drawer-plans", onPlans),
            DrawerEntry("files", EzerIcons.Doc, S.design.fileLibraryTitle, S.design.fileLibraryTitle, S.chat.tileFiles, "drawer-files", onFiles),
            DrawerEntry("browser", EzerIcons.Globe, S.design.drawerBrowser, S.design.drawerBrowser, S.chat.tileBrowser, "drawer-browser", onBrowser),
            DrawerEntry("mini", EzerIcons.Cube, S.design.miniappFlagTitle, S.design.miniappFlagTitle, S.chat.tileMini, "drawer-miniapps", onMiniApps),
            DrawerEntry("calls", EzerIcons.Handset, S.chat.drawerCalls, S.chat.dockCalls, S.chat.tileCalls, "drawer-calls", onCalls),
            DrawerEntry("teach", EzerIcons.Hand, S.design.teachTitle, S.chat.dockTeach, S.chat.tileTeach, "drawer-teach", onTeach),
            DrawerEntry("project", EzerIcons.FolderPlus, S.chat.drawerNewProject, S.chat.dockProject, S.chat.tileProject, "drawer-new-project", onNewProject),
        ).filter { it.key != "project" || !showProjectsSection }.map {
            // The page for a new project opens over the menu, which stays.
            if (it.key == "project") it else it.copy(onClick = { DrawerReturn.leaving(side); it.onClick() })
        }
        val board = rememberBoardOrder(entries.map { it.key })
        val facts = rememberBoardFacts(open)
        val byKey = entries.associateBy { it.key }
        if (searchActive && !selecting) SearchArchiveFilterRow(searchFilter, onSearchFilterChange)
        val towards = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
        var barHeight by remember { mutableStateOf(64.dp) }
        val normalList = rememberLazyListState()
        val folds = rememberDrawerFolds()
        val days = remember(sections.recent) { chatDays(sections.recent, System.currentTimeMillis()) }
        val normalFirst = if (barShown) FAVOURITES_KEY else drawerNormalFirstKey(sections, showProjectsSection, days.firstOrNull()?.first, hasArchiveEntry = !selecting && archived.isNotEmpty())
        var lastNormalFirst by remember { mutableStateOf<String?>(null) }
        val mode = when {
            searchActive -> DrawerListMode.Search
            archivedView -> DrawerListMode.Archive
            else -> DrawerListMode.Normal
        }
        val terms = remember(query) { ConversationSearch.termsOf(query) }
        val archiveGrouping = remember(archived) { archiveGroups(archived, System.currentTimeMillis()) }
        Box(Modifier.fillMaxWidth().weight(1f).imePadding()) {
        val sides = EzerMotion.standard<IntOffset>(EzerTheme.reduceMotion)
        if (open) AnimatedContent(
            // Searching finds chats and features alike, so it shows on the side of the chats.
            if (mode == DrawerListMode.Normal && barShown) side else DrawerSide.Chats,
            transitionSpec = {
                val way = if (targetState == DrawerSide.Apps) 1 else -1
                slideInHorizontally(sides) { it * way * towards } togetherWith slideOutHorizontally(sides) { -it * way * towards }
            },
            label = "drawer-sides",
        ) { shown ->
            if (shown == DrawerSide.Apps) DrawerBoard(entries, board, facts.lines, barHeight)
            else key(mode) {
                val list = when (mode) {
                    DrawerListMode.Normal -> normalList
                    DrawerListMode.Search, DrawerListMode.Archive -> rememberLazyListState()
                }
                if (mode == DrawerListMode.Normal) {
                    LaunchedEffect(normalFirst) {
                        val firstVisibleKey = normalList.layoutInfo.visibleItemsInfo.firstOrNull()?.key
                        if (shouldResetDrawerScrollToTop(lastNormalFirst, normalFirst, firstVisibleKey, normalList.firstVisibleItemScrollOffset)) {
                            normalList.requestScrollToItem(0)
                        }
                        lastNormalFirst = normalFirst
                    }
                } else if (mode == DrawerListMode.Search) {
                    LaunchedEffect(query, searchFilter) {
                        list.requestScrollToItem(0)
                    }
                }
                val found = rememberElsewhere(searchActive && !selecting, terms)
                var allFound by remember(query) { mutableStateOf(false) }
                CompositionLocalProvider(LocalDrawerReveal provides reveal) {
                LazyColumn(
                    Modifier.fillMaxSize(), state = list,
                    contentPadding = PaddingValues(bottom = if (barShown) barHeight + 12.dp else 12.dp),
                ) {
                    if (searchActive) {
                        if (searchFilter == SearchArchiveFilter.All) elsewhere(found.orEmpty(), terms, allFound, onAll = { allFound = true }, onOpen = onElsewhere)
                        item("h-search") { SectionLabel(S.chat.drawerSearchResults) }
                        if (search?.searching != false) item("searching") { SearchHint(S.chat.drawerSearching) }
                        items(search?.hits.orEmpty(), key = { "s-${it.id}" }) {
                            ConversationEntry(
                                it, onOpen, onActions, terms,
                                selecting = selecting, selected = it.id in selected, onToggleSelect = onToggleSelect,
                                showArchivedMark = searchFilter != SearchArchiveFilter.Archived, showProjectMark = true,
                            )
                        }
                        if (search != null && !search.searching && search.hits.isEmpty() && found?.isEmpty() != false) {
                            item("search-empty") { SearchEmpty(query) }
                        }
                        if (search?.truncated == true) {
                            item("search-more") { SearchHint(S.chat.drawerSearchTruncated(count = ConversationSearch.MAX_HITS)) }
                        }
                    } else if (archivedView) {
                        item("h-archive") { ArchiveHeader(archived.size, onExitArchive) }
                        if (archived.isEmpty()) item("archive-empty") { ArchiveEmpty() }
                        archiveGrouping.forEach { group ->
                            item("h-archive-${group.period.name}") { SectionLabel(archivePeriodLabel(group.period)) }
                            items(group.rows, key = { "a-${it.id}" }) {
                                ConversationEntry(
                                    it, onOpen, onActions, showArchivedMark = false, showProjectMark = true,
                                    selecting = selecting, selected = it.id in selected, onToggleSelect = onToggleSelect,
                                )
                            }
                        }
                    } else {
                        if (barShown) item(FAVOURITES_KEY) {
                            Column {
                                DrawerFavourites(board.order.take(FAVOURITES).mapNotNull(byKey::get), onArrange = { side = DrawerSide.Apps })
                                facts.now?.let { now -> byKey[now.key]?.let { DrawerNow(now, it, Modifier.drawerArrives()) } }
                            }
                        }
                        if (permanent && !selecting) onShowScreen?.let { item("screen") {
                            Column(Modifier.padding(horizontal = 12.dp)) { NavEntry(EzerIcons.Screens, S.chat.screensPreview, onClick = it) }
                        } }
                        if (sections.running.isNotEmpty()) {
                            item("h-running") { SectionLabel(S.design.drawerRunning) }
                            items(sections.running, key = { "r-${it.id}" }) {
                                if (selecting) ConversationEntry(it, onOpen, onActions, selecting = true, selected = it.id in selected, onToggleSelect = onToggleSelect, showProjectMark = true)
                                else LiveRow(it, onOpen = { onOpen(it) }, onStop = it.id?.let { id -> { onStop(id) } }, Modifier.animateItem())
                            }
                        }
                        if (sections.pinned.isNotEmpty()) {
                            val folded = !selecting && folds.closed(PINNED_FOLD, first = true)
                            item("h-pinned") { FoldHeader(S.chat.drawerPinned, sections.pinned.size, folded, onToggle = { folds.toggle(PINNED_FOLD, first = true) }, enabled = !selecting, modifier = Modifier.animateItem()) }
                            if (!folded) items(sections.pinned, key = { "p-${it.id}" }) {
                                ConversationEntry(
                                    it, onOpen, onActions, swipe = onSwipe, modifier = Modifier.animateItem(), selecting = selecting, selected = it.id in selected,
                                    onToggleSelect = onToggleSelect,
                                )
                            }
                        }
                        if (showProjectsSection) {
                            item("h-projects") { ProjectsHeader(Modifier.animateItem(), onNewProject = onNewProject) }
                            sections.projects.forEach { group ->
                                val collapsed = group.project.id in collapsedProjects
                                item("proj-h-${group.project.id}") {
                                    ProjectGroupHeader(
                                        project = group.project,
                                        count = group.rows.size,
                                        collapsed = collapsed,
                                        onToggle = { onToggleProject(group.project.id) },
                                        onNewChat = { onNewInProject(group.project.id) },
                                        onActions = { bounds -> onProjectActions(group.project, bounds) },
                                        modifier = Modifier.animateItem(),
                                    )
                                }
                                if (!collapsed) {
                                    if (group.rows.isEmpty()) {
                                        item("proj-empty-${group.project.id}") {
                                            Text(
                                                S.chat.drawerProjectEmpty,
                                                Modifier.animateItem().padding(start = ProjectContentStart, end = 20.dp, top = 2.dp, bottom = 6.dp),
                                                style = EzerType.Hint, color = c.ink3,
                                            )
                                        }
                                    } else {
                                        items(group.rows, key = { "proj-${group.project.id}-${it.id}" }) {
                                            ConversationEntry(
                                                it, onOpen, onActions, selecting = selecting, selected = it.id in selected,
                                                swipe = onSwipe, modifier = Modifier.animateItem(), onToggleSelect = onToggleSelect, indent = ProjectRowIndent,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (noChats) item("no-chats") { EmptyNote(S.chat.drawerNoChats, icon = EzerIcons.Chats) }
                        days.forEachIndexed { at, (day, rows) ->
                            // While chats are being chosen every one of them is in sight.
                            val folded = !selecting && folds.closed(day.name, first = at == 0)
                            item("h-${day.name}") { FoldHeader(chatDayLabel(day), rows.size, folded, onToggle = { folds.toggle(day.name, first = at == 0) }, enabled = !selecting, modifier = Modifier.animateItem()) }
                            if (!folded) items(rows, key = { "c-${it.id}" }) {
                                ConversationEntry(
                                    it, onOpen, onActions, selecting = selecting, selected = it.id in selected,
                                    onToggleSelect = onToggleSelect, swipe = onSwipe, modifier = Modifier.animateItem(),
                                )
                            }
                        }
                    }
                    if (!searchActive && !selecting && !archivedView && archived.isNotEmpty()) {
                        item("archive-entry") { ArchiveEntry(archived.size, onOpenArchive) }
                    }
                    item(DRAWER_END_KEY) { Box(Modifier.height(1.dp)) }
                }
                }
            }
        }
        if (barShown) {
            DrawerBottomBar(
                onHeight = { barHeight = it },
                searching = searchMode, canSearch = canSearch,
                query = query, onQueryChange = onQueryChange,
                onFocusChange = { searchFocused = it },
                onCancel = {
                    onQueryChange("")
                    focusManager.clearFocus()
                },
                settingsDot = !readiness(check).second,
                onSettings = { DrawerReturn.leaving(side); onSettings() },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        }
        deleteBatch?.let { DeleteStatusBar(it) }
        archiveBatch?.let { ArchiveStatusBar(it) }
        if (!selecting) archiveUndo?.let { ArchiveUndoBar(it, onUndoArchive) }
        if (selecting) {
            val archivedSelection = if (searchResults == null) archivedView else searchResults.selectedArchiveState(selected, searchFilter)
            SelectBar(selectedCount, allSelected, onSelectAll, archivedSelection, onArchiveSelected, onUnarchiveSelected, onDeleteSelected)
        }
    }
}

private const val FAVOURITES_KEY = "favourites"

private enum class DrawerListMode { Normal, Search, Archive }
