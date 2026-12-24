package com.shlok.ezer.files.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.ConversationSummary
import com.shlok.ezer.chat.FileLibrary
import com.shlok.ezer.chat.FileLibrarySnapshot
import com.shlok.ezer.chat.FileSource
import com.shlok.ezer.chat.LibraryFile
import com.shlok.ezer.task.DeviceImportStore
import kotlinx.coroutines.flow.catch
import com.shlok.ezer.ui.components.*
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import com.shlok.ezer.chat.ChatTarget
import com.shlok.ezer.chat.ChatTitleFormat
import com.shlok.ezer.chat.ui.ChatViewModel
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.chat

internal data class LibraryRow(
    val key: String,
    val name: String,
    val size: String,
    val at: Long?,
    val conversations: List<String>,
    val input: Boolean,
    val handle: LibraryFileHandle,
    
    val source: FileSource?,
    val deviceImport: Boolean = false,
) {
    val type = LibraryFileType.of(name)
}

private data class LibraryLoaded(
    val rows: List<LibraryRow>,
    val titles: Map<String, String>,
    
    val archived: Set<String>,
    val partial: Boolean,
    val failed: Boolean = false,
    
    val projectIds: Map<String, String> = emptyMap(),
)

internal fun libraryConversationDisplay(
    id: String,
    titles: Map<String, String>,
    projectIds: Map<String, String>,
    projectNames: Map<String, String>,
): String? {
    val title = titles[id] ?: return null
    val project = projectIds[id]?.let(projectNames::get)?.takeIf { it.isNotBlank() }
    return if (project != null) "$project / $title" else title
}

internal fun fileLibraryTarget(source: FileSource, input: Boolean): ChatTarget =
    if (input) ChatTarget.Message(source.turnIndex, source.steerIndex) else ChatTarget.Files(source.turnIndex)

private data class LibraryBatchResult(val outcome: LibraryBatchOutcome, val targetId: String)

internal data class LibraryLoadResult(
    val snapshot: FileLibrarySnapshot?,
    val titles: Map<String, String>,
    val archived: Set<String>,
    val partial: Boolean,
    val projectIds: Map<String, String> = emptyMap(),
)

internal fun loadLibraryData(
    snapshot: () -> FileLibrarySnapshot,
    summaries: () -> List<ConversationSummary>,
    draftTitles: Map<String, String>,
    fallbackTitle: (String) -> String?,
): LibraryLoadResult {
    var partial = false
    fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        partial = true
        null
    }
    val files = attempt(snapshot)
    val listed = attempt(summaries)
    val names = listed?.associate { it.id to ChatTitleFormat.plainTitle(it.title) }?.toMutableMap() ?: draftTitles.toMutableMap()
    val archived = listed.orEmpty().filter { it.archivedAt != null }.map { it.id }.toSet()
    val projectIds = listed.orEmpty().mapNotNull { s -> s.projectId?.let { s.id to it } }.toMap()
    draftTitles.forEach { (id, title) -> names.putIfAbsent(id, title) }
    files?.files?.forEach { file ->
        val ids = when (file) {
            is LibraryFile.Input -> file.sources.map { it.source.conversationId }
            is LibraryFile.Output -> file.sources.map { it.source.conversationId }
        }
        ids.distinct().forEach { id ->
            if (id !in names) names[id] = attempt { fallbackTitle(id) } ?: id
        }
    }
    return LibraryLoadResult(files, names, archived, partial || files?.hasReadFailures == true, projectIds)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileLibraryScreen(
    vm: ChatViewModel,
    initialConversation: String?,
    fromDrawer: Boolean,
    onBack: () -> Unit,
    onAdded: (String) -> Boolean,
    
    onOpenSource: (String, ChatTarget) -> Boolean = { _, _ -> false },
    conversationStore: ConversationStore? = null,
    addBatch: suspend (Context, ChatViewModel, String, List<LibraryFileHandle>, (Int, Int) -> Unit) -> LibraryBatchOutcome =
        { context, viewModel, target, sources, progress -> LibraryFileActions.addAllToDraft(context, viewModel, target, sources, progress) },
    shareBatch: suspend (Context, List<LibraryFileHandle>, (Int, Int) -> Unit) -> LibraryShareOutcome =
        { context, sources, progress -> LibraryFileActions.shareAll(context, sources, progress) },
) {
    val context = LocalContext.current
    val store = remember(conversationStore) { conversationStore ?: ConversationStore.shared(context) }
    val imports = remember(context) { DeviceImportStore.get(context) }
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(store) { store.changes.collect { revision++ } }
    LaunchedEffect(imports) { imports.recordsFlow().catch { revision++ }.collect { revision++ } }
    val drafts by vm.draftConversations.collectAsStateWithLifecycle()
    val currentConversation = vm.ui.collectAsStateWithLifecycle().value.conversationId
    val loaded by produceState<LibraryLoaded?>(null, revision, drafts) {
        value = try { withContext(Dispatchers.IO) {
            val result = loadLibraryData(
                snapshot = { FileLibrary(store).snapshot() },
                summaries = { vm.withDrafts(store.list(includeArchived = true)) },
                draftTitles = drafts.associate { it.id to ChatTitleFormat.plainTitle(it.title) },
                fallbackTitle = { id -> store.title(id)?.let(ChatTitleFormat::plainTitle) },
            )
            var importReadFailed = false
            val importRecords = try { imports.allRecords() } catch (_: Exception) {
                importReadFailed = true
                emptyList()
            }
            val rows = result.snapshot?.files.orEmpty().mapNotNull { file ->
                when (file) {
                    is LibraryFile.Input -> file.sources.maxByOrNull { it.source.atMs ?: Long.MIN_VALUE }?.let { latest ->
                        LibraryRow(
                            LibrarySelection.inputKey(latest.source.conversationId, file.path),
                            file.name, latest.sizeLabel, file.latestAtMs,
                            file.sources.map { it.source.conversationId }.distinct(), true,
                            LibraryFileHandle.Workspace(latest.source.conversationId, file.path),
                            latest.source,
                        )
                    }
                    is LibraryFile.Output -> file.sources.maxByOrNull { it.source.atMs ?: Long.MIN_VALUE }?.let { latest ->
                        LibraryRow(
                            LibrarySelection.outputKey(latest.file, latest.source),
                            latest.file.name, ChatViewModel.sizeLabel(latest.file.size), file.latestAtMs,
                            file.sources.map { it.source.conversationId }.distinct(), false, LibraryFileHandle.Exported(latest.file),
                            latest.source,
                        )
                    }
                }
            } + importRecords.map { record ->
                LibraryRow(
                    "device-import:${record.id}", record.workspacePath.substringAfterLast('/'),
                    ChatViewModel.sizeLabel(record.size), record.importedAt, listOf(record.conversationId), true,
                    LibraryFileHandle.Workspace(record.conversationId, record.workspacePath), null, deviceImport = true,
                )
            }
            val titles = result.titles.toMutableMap()
            importRecords.forEach { record -> titles.putIfAbsent(record.conversationId, record.conversationId) }
            LibraryLoaded(rows.sortedByDescending { it.at ?: Long.MIN_VALUE }, titles, result.archived,
                result.partial || importReadFailed, failed = result.snapshot == null && importReadFailed, projectIds = result.projectIds)
        } } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            LibraryLoaded(emptyList(), emptyMap(), emptySet(), partial = false, failed = true)
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var conversation by rememberSaveable { mutableStateOf(if (fromDrawer) null else initialConversation ?: "") }
    var source by rememberSaveable { mutableIntStateOf(0) }
    var type by rememberSaveable { mutableStateOf<LibraryFileType?>(null) }
    var conversationMenu by remember { mutableStateOf(false) }
    var sourceMenu by remember { mutableStateOf(false) }
    var typeMenu by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf<LibraryRow?>(null) }
    var actionsFor by remember { mutableStateOf<LibraryRow?>(null) }
    var actionsAvailable by remember { mutableStateOf<Boolean?>(null) }
    var choosingBatch by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var shareWorking by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0 to 0) }
    var error by remember { mutableStateOf<(() -> String)?>(null) }
    var savedElsewhere by remember { mutableStateOf(false) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selectedList by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var batchResult by remember { mutableStateOf<LibraryBatchResult?>(null) }
    var shareResult by remember { mutableStateOf<LibraryShareOutcome?>(null) }
    val selected = selectedList.toSet()
    val allRows = loaded?.rows.orEmpty()
    val rows = allRows.filter {
        it.name.contains(query.trim(), ignoreCase = true) &&
            (conversation == null || conversation in it.conversations) &&
            (source == 0 || (source == 1) == it.input) &&
            (type == null || type == it.type)
    }
    val titles = loaded?.titles.orEmpty()
    val projectIds = loaded?.projectIds.orEmpty()
    val projects by vm.projects.collectAsStateWithLifecycle()
    val projectNames = remember(projects) { projects.associate { it.id to it.name } }
    fun displayTitle(id: String): String? = libraryConversationDisplay(id, titles, projectIds, projectNames)
    val archivedIds = loaded?.archived.orEmpty()
    val rowKeys = allRows.map { it.key }
    LaunchedEffect(rowKeys) {
        if (selectedList.any { it !in rowKeys }) selectedList = selectedList.filter { it in rowKeys }
        if (selecting && rowKeys.isEmpty()) {
            selecting = false
            selectedList = emptyList()
        }
    }
    fun exitSelection() {
        selecting = false
        selectedList = emptyList()
    }
    BackHandler { if (selecting && !working) exitSelection() else onBack() }
    fun add(item: LibraryRow, id: String) {
        scope.launch {
            working = true
            val result = LibraryFileActions.addToDraft(context, vm, id, item.handle)
            working = false
            if (result == LibraryAttachmentResult.Added) savedElsewhere = !onAdded(id) else error = S.chat::fileLibraryError
        }
    }
    
    fun addOne(item: LibraryRow) {
        if (working) return
        when {
            fromDrawer -> choosing = item
            initialConversation != null -> add(item, initialConversation)
            vm.ui.value.conversationId == null -> add(item, vm.libraryTargetConversation())
            else -> error = S.chat::fileLibraryError
        }
    }
    fun preview(item: LibraryRow) {
        if (working) return
        scope.launch {
            working = true
            error = if (!LibraryFileActions.preview(context, item.handle)) S.chat::fileLibraryError else null
            working = false
        }
    }
    
    fun openInChat(item: LibraryRow) {
        if (working) return
        val source = item.source ?: return
        if (!onOpenSource(source.conversationId, fileLibraryTarget(source, item.input))) {
            error = S.chat::fileLibraryOpenFailed
        }
    }
    fun shareOne(item: LibraryRow) {
        if (working) return
        scope.launch {
            working = true
            error = if (!LibraryFileActions.share(context, item.handle)) S.chat::fileLibraryError else null
            working = false
        }
    }
    fun enterSelection(item: LibraryRow) {
        if (working) return
        selecting = true
        selectedList = listOf(item.key)
    }
    fun addSelected(targetId: String) {
        if (working) return
        val items = allRows.filter { it.key in selected }
        if (items.isEmpty()) return
        scope.launch {
            working = true
            shareWorking = false
            progress = 0 to items.size
            val outcome = addBatch(context, vm, targetId, items.map { it.handle }) { done, total -> progress = done to total }
            working = false
            if (outcome.unavailable) {
                error = S.chat::fileLibraryTargetUnavailable
                return@launch
            }
            if (outcome.failed.isEmpty() && outcome.overLimit == 0 && outcome.accepted > 0) {
                exitSelection()
                if (!onAdded(targetId)) savedElsewhere = true
            } else {
                batchResult = LibraryBatchResult(outcome, targetId)
            }
        }
    }
    fun shareSelected() {
        if (working) return
        val items = allRows.filter { it.key in selected }
        if (items.isEmpty()) return
        scope.launch {
            working = true
            shareWorking = true
            progress = 0 to items.size
            val outcome = shareBatch(context, items.map { it.handle }) { done, total -> progress = done to total }
            working = false
            shareWorking = false
            if (outcome.failed.isNotEmpty()) shareResult = outcome
        }
    }
    fun chooseTarget() {
        if (working) return
        when {
            fromDrawer -> choosingBatch = true
            initialConversation != null -> addSelected(initialConversation)
            else -> addSelected(vm.libraryTargetConversation())
        }
    }
    val sourceLabel = (when (source) {
        1 -> S.chat.fileLibraryInput
        2 -> S.chat.fileLibraryOutput
        else -> S.chat.fileLibrarySources
    })
    val conversationLabel = conversation?.let { displayTitle(it) ?: S.chat.fileLibraryCurrent }
        ?: S.chat.fileLibraryAll
    val typeLabel = type?.label?.invoke() ?: S.chat.fileLibraryTypeAll
    PageBackground {
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            if (selecting) {
                LibrarySelectionTopBar(
                    count = selectedList.size,
                    allSelected = rows.isNotEmpty() && rows.all { it.key in selected },
                    canSelectAll = rows.isNotEmpty(),
                    working = working,
                    onCancel = { exitSelection() },
                    onSelectAll = { selectedList = LibrarySelection.toggleAll(selectedList.toSet(), rows.map { it.key }).toList() },
                )
                Row(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 2.dp)) {
                    Text(
                        "$conversationLabel · $sourceLabel · $typeLabel", Modifier.weight(1f).testTag("file-library-scope"),
                        style = EzerType.Hint, color = EzerTheme.colors.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        S.chat.fileLibraryFileCount(count = rows.size), Modifier.padding(start = 12.dp),
                        style = EzerType.Hint, color = EzerTheme.colors.ink3, maxLines = 1,
                    )
                }
            } else {
                LibraryTopBar(
                    canSelect = rows.isNotEmpty(),
                    working = working,
                    onBack = onBack,
                    onSelect = { selecting = true },
                )
                Column(Modifier.padding(horizontal = EzerTheme.rowInset)) {
                    SearchField(query, { query = it }, S.chat.fileLibrarySearch, Modifier.testTag("file-library-search"))
                    FlowRow(
                        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val pillMaxWidth = ((LocalConfiguration.current.screenWidthDp.dp - 32.dp - 10.dp) / 2).coerceAtLeast(120.dp)
                        LibraryFilterPill(
                            label = conversationLabel,
                            active = conversation != null,
                            expanded = conversationMenu,
                            onToggle = { conversationMenu = true },
                            onDismiss = { conversationMenu = false },
                            modifier = Modifier.widthIn(max = pillMaxWidth),
                        ) {
                            FilterMenuItem(S.chat.fileLibraryAll, conversation == null) {
                                conversation = null
                                conversationMenu = false
                            }
                            titles.forEach { (id, title) ->
                                FilterMenuItem(displayTitle(id) ?: title, conversation == id) {
                                    conversation = id
                                    conversationMenu = false
                                }
                            }
                            if (initialConversation != null && initialConversation !in titles) {
                                FilterMenuItem(S.chat.fileLibraryCurrent, conversation == initialConversation) {
                                    conversation = initialConversation
                                    conversationMenu = false
                                }
                            }
                        }
                        LibraryFilterPill(
                            label = sourceLabel,
                            active = source != 0,
                            expanded = sourceMenu,
                            onToggle = { sourceMenu = true },
                            onDismiss = { sourceMenu = false },
                            modifier = Modifier.widthIn(max = pillMaxWidth),
                        ) {
                            listOf(S.chat.fileLibrarySources, S.chat.fileLibraryInput, S.chat.fileLibraryOutput).forEachIndexed { index, text ->
                                FilterMenuItem(text, source == index) {
                                    source = index
                                    sourceMenu = false
                                }
                            }
                        }
                        LibraryFilterPill(
                            label = typeLabel,
                            active = type != null,
                            expanded = typeMenu,
                            onToggle = { typeMenu = true },
                            onDismiss = { typeMenu = false },
                            modifier = Modifier.widthIn(max = pillMaxWidth).testTag("file-library-type-filter"),
                        ) {
                            FilterMenuItem(S.chat.fileLibraryTypeAll, type == null) {
                                type = null
                                typeMenu = false
                            }
                            LibraryFileType.entries.forEach { option ->
                                FilterMenuItem(option.label(), type == option) {
                                    type = option
                                    typeMenu = false
                                }
                            }
                        }
                    }
                }
            }
            if (loaded?.partial == true && loaded?.failed == false) {
                Row(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(S.chat.fileLibraryPartial, Modifier.weight(1f).padding(vertical = 12.dp), style = EzerType.Hint, color = EzerTheme.colors.warn)
                    TextButton(onClick = { revision++ }) { Text(S.chat.fileLibraryRetry) }
                }
            }
            when {
                loaded == null -> LoadingNote(S.chat.fileLibraryLoading)
                loaded?.failed == true -> ErrorNote(
                    S.chat.fileLibraryLoadFailed, onRetry = { revision++ },
                    retryLabel = S.chat.fileLibraryRetry,
                )
                rows.isEmpty() -> EmptyNote(if (allRows.isEmpty()) S.chat.fileLibraryNone else S.chat.fileLibraryEmpty)
                else -> {
                    val groups = rows.groupBy { row ->
                        row.at?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
                    }
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth().testTag("file-library-list"),
                        contentPadding = PaddingValues(start = 6.dp, end = 6.dp, bottom = 8.dp),
                    ) {
                        groups.forEach { (day, members) ->
                            item(key = "day:${day ?: "unknown"}") {
                                LibraryDayHeader(dayLabel(members.first().at))
                            }
                            itemsIndexed(members, key = { _, item -> item.key }) { index, item ->
                                val available by produceState<Boolean?>(null, item.handle, revision) {
                                    value = null
                                    value = try {
                                        LibraryFileActions.isAvailable(context, item.handle)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        false
                                    }
                                }
                                LibraryFileRow(
                                    item = item,
                                    available = available,
                                    selected = item.key in selected,
                                    selecting = selecting,
                                    working = working,
                                    conversationLabel = item.conversations.joinToString(" · ") { displayTitle(it) ?: it },
                                    fromArchived = item.conversations.any { it in archivedIds },
                                    sourceLabel = (if (item.deviceImport) S.chat.devDeviceFiles else if (item.input) S.chat.fileLibraryInput else S.chat.fileLibraryOutput),
                                    divider = index > 0,
                                    onOpen = { preview(item) },
                                    onLongPress = { enterSelection(item) },
                                    onToggle = { selectedList = LibrarySelection.toggle(selectedList.toSet(), item.key).toList() },
                                    onMore = {
                                        actionsAvailable = available
                                        actionsFor = item
                                    },
                                )
                            }
                        }
                    }
                    if (!selecting) {
                        Text(
                            S.chat.fileLibraryFileCount(count = rows.size),
                            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
                            style = EzerType.Hint, color = EzerTheme.colors.ink3, textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            if (selecting) {
                LibraryBatchBar(
                    count = selectedList.size,
                    working = working,
                    sharing = shareWorking,
                    done = progress.first,
                    total = progress.second,
                    onShare = { shareSelected() },
                    onAdd = { chooseTarget() },
                )
            }
        }
    }
    actionsFor?.let { item ->
        val canOpenInChat = item.source != null
        val openInChatAction = SheetAction(
            S.chat.fileLibraryOpenInChat, icon = EzerIcons.Message,
        ) { openInChat(item) }
        val actions = if (actionsAvailable == false) buildList {
            add(SheetAction(S.chat.fileLibraryRetry, icon = EzerIcons.Refresh) { revision++ })
            if (canOpenInChat) add(openInChatAction)
        } else buildList {
            add(SheetAction(S.chat.fileLibraryPreview, icon = EzerIcons.Eye) { preview(item) })
            add(SheetAction(S.chat.fileLibraryAdd, icon = EzerIcons.ListPlus) { addOne(item) })
            add(SheetAction(S.chat.fileLibraryShare, icon = EzerIcons.Share) { shareOne(item) })
            if (canOpenInChat) add(openInChatAction)
        }
        ActionSheet(title = item.name, actions = actions, onDismiss = { actionsFor = null })
    }
    choosing?.let { item ->
        EzerDialog(onDismissRequest = { choosing = null }, title = { Text(S.chat.fileLibraryChoose) }, text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                Text(S.chat.fileLibraryNew, Modifier.fillMaxWidth().clickable {
                    choosing = null
                    add(item, store.newConversation())
                }.padding(vertical = 12.dp))
                titles.forEach { (id, title) -> Text(displayTitle(id) ?: title, Modifier.fillMaxWidth().clickable {
                    choosing = null
                    add(item, id)
                }.padding(vertical = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (currentConversation == null) Text(S.chat.fileLibraryCurrent, Modifier.fillMaxWidth().clickable {
                    choosing = null
                    add(item, vm.libraryTargetConversation())
                }.padding(vertical = 12.dp))
            }
        }, confirmButton = { TextButton(onClick = { choosing = null }) { Text(S.design.cancel) } })
    }
    if (choosingBatch) {
        EzerDialog(onDismissRequest = { choosingBatch = false }, title = { Text(S.chat.fileLibraryChoose) }, text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                Text(S.chat.fileLibraryNew, Modifier.fillMaxWidth().clickable {
                    choosingBatch = false
                    addSelected(store.newConversation())
                }.padding(vertical = 12.dp))
                titles.forEach { (id, title) -> Text(displayTitle(id) ?: title, Modifier.fillMaxWidth().clickable {
                    choosingBatch = false
                    addSelected(id)
                }.padding(vertical = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (initialConversation != null && initialConversation !in titles) Text(S.chat.fileLibraryCurrent, Modifier.fillMaxWidth().clickable {
                    choosingBatch = false
                    addSelected(initialConversation)
                }.padding(vertical = 12.dp))
                if (currentConversation == null) Text(S.chat.fileLibraryCurrent, Modifier.fillMaxWidth().clickable {
                    choosingBatch = false
                    addSelected(vm.libraryTargetConversation())
                }.padding(vertical = 12.dp))
            }
        }, confirmButton = { TextButton(onClick = { choosingBatch = false }) { Text(S.design.cancel) } })
    }
    batchResult?.let { result ->
        val outcome = result.outcome
        EzerDialog(
            onDismissRequest = { batchResult = null },
            title = { Text(S.chat.fileLibraryBatchTitle) },
            text = {
                Column {
                    Text(S.chat.fileLibraryBatchSummary(added = outcome.added, already = outcome.duplicates, failed = outcome.overLimit + outcome.failed.size))
                    if (outcome.failed.isNotEmpty()) {
                        val shown = outcome.failed.take(5).joinToString(S.data.listSep)
                        Text(
                            S.chat.fileLibraryBatchFailedNames(files = if (outcome.failed.size > 5) "$shown…" else shown),
                            Modifier.padding(top = 8.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    batchResult = null
                    exitSelection()
                    if (outcome.accepted > 0 && !onAdded(result.targetId)) savedElsewhere = true
                }, modifier = Modifier.testTag("file-library-batch-done")) {
                    Text(if (outcome.accepted > 0) S.chat.fileLibraryViewDraft else S.device.done)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    batchResult = null
                    selectedList = emptyList()
                    selecting = true
                }, modifier = Modifier.testTag("file-library-batch-continue")) {
                    Text(S.chat.fileLibraryKeepSelecting)
                }
            },
        )
    }
    shareResult?.let { outcome ->
        EzerDialog(
            onDismissRequest = { shareResult = null },
            title = { Text(S.chat.fileLibraryShare) },
            text = {
                Column {
                    Text(S.chat.fileLibraryShareSummary(shared = outcome.shared, failed = outcome.failed.size))
                    val shown = outcome.failed.take(5).joinToString(S.data.listSep)
                    Text(
                        S.chat.fileLibraryShareFailedNames(files = if (outcome.failed.size > 5) "$shown…" else shown),
                        Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { shareResult = null }, modifier = Modifier.testTag("file-library-share-done")) {
                    Text(S.device.done)
                }
            },
        )
    }
    error?.let { message ->
        EzerDialog(onDismissRequest = { error = null }, text = { Text(message()) }, confirmButton = { TextButton(onClick = { error = null }) { Text(S.device.done) } })
    }
    if (savedElsewhere) EzerDialog(onDismissRequest = { savedElsewhere = false }, text = { Text(S.chat.fileLibraryDraftSaved) }, confirmButton = { TextButton(onClick = { savedElsewhere = false }) { Text(S.device.done) } })
}
