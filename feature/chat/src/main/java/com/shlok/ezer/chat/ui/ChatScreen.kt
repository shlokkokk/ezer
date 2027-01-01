package com.shlok.ezer.chat.ui


import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.rememberLeave
import androidx.compose.foundation.layout.BoxWithConstraints
import com.shlok.ezer.ui.components.pageSides
import com.shlok.ezer.i18n.TaskUiCopy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.gestures.scrollBy
import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.core.engine.frontdesk.DeskTaskPhase
import com.shlok.ezer.core.engine.frontdesk.DeskTaskView
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.settings.RecommendedTask
import com.shlok.ezer.settings.TaskTemplate
import com.shlok.ezer.settings.RecommendedTaskStore
import com.shlok.ezer.ui.components.PageBackground
import com.shlok.ezer.ui.components.ScrollToBottomButton
import com.shlok.ezer.ui.components.fadeBehindButton
import com.shlok.ezer.ui.components.scrollListToBottom
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.voice.HoldToTalk
import com.shlok.ezer.voice.VoiceSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import com.shlok.ezer.core.engine.model.ModelSwitch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import com.shlok.ezer.files.ui.DeviceFileBrowser
import com.shlok.ezer.chat.ui.PhoneSetupLine
import com.shlok.ezer.ui.LocalAdaptiveLayout
import com.shlok.ezer.voice.ui.voiceDim
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.chat

@Composable
fun ChatScreen(
    vm: ChatViewModel,
    check: Prerequisites.Check,
    frames: StateFlow<Bitmap?>,
    webOpen: StateFlow<Boolean>,
    
    pipInput: StateFlow<com.shlok.ezer.cap.phone.display.PipInput?> = MutableStateFlow(null),
    screens: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    
    pipSoundOn: StateFlow<Boolean> = MutableStateFlow(false),
    reduceMotion: Boolean,
    
    onOpenDrawer: () -> Unit,
    
    openSettings: () -> Unit,
    
    openUsage: () -> Unit = {},
    
    onOpenBrowser: () -> Unit = {},
    openRun: (String) -> Unit = {},
    
    phoneSetupNeed: com.shlok.ezer.cap.phone.setup.PhoneSetupPrompt.Need? = null,
    openPhoneSetup: () -> Unit = {},
    
    voice: VoiceSource? = null,
    
    openSpeechModel: () -> Unit = {},
    
    openVoicePacks: () -> Unit = {},
    
    onOpenTeach: (String) -> Unit = {},
    
    recommendations: RecommendedTaskStore? = null,
    
    onOpenPersonas: () -> Unit = {},
    
    onVoiceCall: (() -> Unit)? = null,
    
    openDeskRun: (taskId: String, phase: com.shlok.ezer.core.engine.frontdesk.DeskTaskPhase) -> Unit = { _, _ -> },
    
    openCallSettings: () -> Unit = {},
    switches: StateFlow<Map<String, List<ModelSwitch>>> = MutableStateFlow(emptyMap()),
    saveTaskDialog: @Composable (store: RecommendedTaskStore, prompt: String, onDismiss: () -> Unit) -> Unit = { _, _, _ -> },
    fillTaskDialog: @Composable (title: String, prompt: String, onDismiss: () -> Unit, onFill: (String) -> Unit) -> Unit = { _, _, _, _ -> },
) {
    val problemTitle = LocalChatSlots.current.problemTitle
    val firstCompose = remember { arrayOf(true) }
    if (firstCompose[0]) {
        firstCompose[0] = false
        com.shlok.ezer.diag.traceSection("Ezer:ChatScreen.firstCompose") {}
    }
    val recommendationStore = recommendations
        ?: (LocalContext.current.applicationContext as? com.shlok.ezer.settings.RecommendedTaskStore.Owner)?.recommendedTasks
    val appContext = LocalContext.current.applicationContext
    val recommendedTasksFlow = remember(recommendationStore) {
        recommendationStore?.also {
            it.ensureLoaded(seed = { ChatCopy.recommendationSeeds() }, retired = { TaskUiCopy.RETIRED_SEEDS })
        }?.tasks
            ?: MutableStateFlow<List<RecommendedTask>>(emptyList())
    }
    val recommendedTasks by recommendedTasksFlow.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val projects by vm.projects.collectAsStateWithLifecycle()
    val currentProject = remember(projects, ui.projectId) { ui.projectId?.let { pid -> projects.firstOrNull { it.id == pid } } }
    var deviceBrowserConversation by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(ui.conversationId, deviceBrowserConversation) {
        if (deviceBrowserConversation != null && deviceBrowserConversation != vm.ui.value.conversationId) deviceBrowserConversation = null
    }
    deviceBrowserConversation?.takeIf { it == ui.conversationId }?.let { id ->
        DeviceFileBrowser(vm, id, ui.attachments.size) { deviceBrowserConversation = null }
    }
    val pendingJump by vm.jump.collectAsStateWithLifecycle()
    val callLog by remember(ui.conversationId) { vm.calls(ui.conversationId) }.collectAsStateWithLifecycle(emptyList())
    val calls = remember(ui.exchanges, callLog) { callMarks(ui.exchanges, callLog) }
    val others by vm.otherRunning.collectAsStateWithLifecycle()
    val keptAny by vm.keptPage.collectAsStateWithLifecycle()
    val kept = keptAny?.takeIf { it.conversationId == ui.conversationId }
    val live by frames.collectAsStateWithLifecycle()
    val webLive by webOpen.collectAsStateWithLifecycle()
    val pipInputLive by pipInput.collectAsStateWithLifecycle()
    var lastFrame by remember { mutableStateOf<Bitmap?>(null) }
    var lastFrameWasWeb by remember { mutableStateOf(false) }
    LaunchedEffect(live, webLive, ui.pip.mode) {
        live?.let {
            lastFrame = it
            if (webLive) lastFrameWasWeb = true
            else if (ui.pip.mode != PipMode.Done) lastFrameWasWeb = false
        }
    }
    val frame = live ?: lastFrame.takeIf { ui.pip.visible && ui.pip.mode == PipMode.Done }
    val webContent = if (ui.pip.mode == PipMode.Done) lastFrameWasWeb else webLive
    val screenTasks by screens.collectAsStateWithLifecycle()
    val deskPip = if (ui.pip.visible) null else ui.deskTasks
        .filter { (it.state == DeskTaskPhase.Running || it.state == DeskTaskPhase.NeedsYou) && it.taskId in screenTasks }
        .sortedWith(compareBy<DeskTaskView> { if (it.state == DeskTaskPhase.NeedsYou) 0 else 1 }.thenByDescending { it.updatedAt })
        .firstOrNull()
    LaunchedEffect(deskPip?.taskId) { deskPip?.let { vm.showDeskScreen(it.taskId) } }
    var deskPipExpanded by remember(ui.conversationId) { mutableStateOf<String?>(null) }
    var deskPipClosed by remember(ui.conversationId) { mutableStateOf(emptySet<String>()) }
    val pip = deskPip?.let {
        PipUi(
            visible = true, mode = if (it.state == DeskTaskPhase.NeedsYou) PipMode.NeedsYou else PipMode.Running,
            expanded = deskPipExpanded == it.taskId && it.taskId !in deskPipClosed, closed = it.taskId in deskPipClosed,
        )
    } ?: ui.pip
    val pipLabel = deskPip?.title?.takeIf { trayOrder(ui.deskTasks).size > 1 }
    rememberSaveable(vm, saver = androidx.compose.runtime.saveable.listSaver(
        save = { model: ChatViewModel -> model.saveDraftTexts() },
        restore = { saved -> vm.also { it.restoreDraftTexts(saved) } },
    )) { vm }
    val input = ui.input
    var pendingExample by rememberSaveable(ui.conversationId) { mutableStateOf<String?>(null) }
    var showUsage by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    var showRecords by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    var showTasks by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    var showExport by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    var showPlus by rememberSaveable { mutableStateOf(false) }
    var showMainModel by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    var showApproval by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    var showThinking by rememberSaveable(ui.conversationId) { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var saveTaskPrompt by remember(ui.conversationId) { mutableStateOf<String?>(null) }
    var fillTaskPrompt by rememberSaveable(ui.conversationId) { mutableStateOf<String?>(null) }
    var fillTaskTitle by rememberSaveable(ui.conversationId) { mutableStateOf("") }
    val fillDraft: (String) -> Unit = { prompt ->
        if (vm.ui.value.input.isEmpty()) vm.input(prompt) else pendingExample = prompt
    }
    val pickTask: (RecommendedTask) -> Unit = { task ->
        if (task.fillIn && TaskTemplate.fields(task.prompt).isNotEmpty()) {
            fillTaskTitle = task.title
            fillTaskPrompt = task.prompt
        } else fillDraft(task.prompt)
    }
    var retryFailures by remember { mutableStateOf<Pair<String, String>?>(null) }
    var voiceHolding by remember { mutableStateOf(false) }
    var editRequest by remember { mutableIntStateOf(0) }
    LaunchedEffect(vm) { vm.writeNow.collect { if (it) { editRequest++; vm.writeNow.value = false } } }
    var composerHeight by rememberSaveable { mutableIntStateOf(0) }
    var composerFocused by remember { mutableStateOf(false) }
    var topHeight by rememberSaveable { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    var jumpHighlight by remember { mutableStateOf<ChatJump?>(null) }
    LaunchedEffect(jumpHighlight) {
        val active = jumpHighlight ?: return@LaunchedEffect
        delay(JUMP_HIGHLIGHT_MS)
        if (jumpHighlight == active) jumpHighlight = null
    }

    var confirmEditSave by remember(ui.conversationId) { mutableStateOf(false) }
    val ask = rememberAsk()
    val leaveEdit = rememberLeave(ui.editing != null && vm.hasPendingEditChanges()) { confirmEditSave = false; vm.cancelEditMessage() }
    var confirmResendTurn by remember(ui.conversationId) { mutableStateOf<Int?>(null) }
    androidx.activity.compose.BackHandler(enabled = ui.editing != null && !confirmEditSave) { leaveEdit() }
    var cardFlash by remember { mutableStateOf<CardFlash?>(null) }
    LaunchedEffect(cardFlash) {
        val active = cardFlash ?: return@LaunchedEffect
        delay(JUMP_HIGHLIGHT_MS)
        if (cardFlash == active) cardFlash = null
    }

    var followingTail by rememberSaveable { mutableStateOf(true) }
    var scrollingToBottom by remember(ui.conversationId) { mutableStateOf(false) }
    var scrollToBottomJob by remember(ui.conversationId) { mutableStateOf<Job?>(null) }
    var previousScrollMarker by rememberSaveable { mutableStateOf<String?>(null) }
    var previousConversation by rememberSaveable { mutableStateOf<String?>(null) }
    val tailThresholdPx = with(density) { TailReach.roundToPx() }
    val stick = remember(listState) { TailStick(listState) }
    LaunchedEffect(listState, tailThresholdPx) {
        var wasScrolling = false
        snapshotFlow { (listState.isScrollInProgress && !stick.moving) to listState.nearTail(tailThresholdPx) }.collect { (scrolling, nearTail) ->
            if (!scrollingToBottom && (scrolling || wasScrolling)) followingTail = nearTail
            wasScrolling = scrolling
        }
    }

    val last = ui.exchanges.lastOrNull()
    val setupRow = phoneSetupRow(phoneSetupNeed, ui.conversationId, ui.exchanges)
    val desk = remember(ui.exchanges, ui.deskTasks) { DeskCards.of(ui.exchanges, ui.deskTasks) }
    val lastTurn = ui.exchanges.lastOrNull()
    val conversationTitle by produceState<String?>(null, ui.conversationId, ui.exchanges.size, lastTurn?.steps?.size, lastTurn?.status?.javaClass) {
        value = ui.conversationId?.let { id -> vm.deskTaskTitles(listOf(id))[id] }
    }
    val needs = ui.deskTasks.filter { it.need != null && it.taskId !in desk.carded }.map { it.taskId }
    val rowCount = chatItemCount(ui.exchanges, kept, setupRow, hasBlocked = ui.blocked != null, calls, needs, desk)
    val visibleMarginPx = with(density) { 32.dp.roundToPx() }
    val visibleKeys by remember(listState, visibleMarginPx) {
        derivedStateOf {
            val info = listState.layoutInfo
            val top = info.viewportStartOffset + info.beforeContentPadding + visibleMarginPx
            val bottom = info.viewportEndOffset - info.afterContentPadding - visibleMarginPx
            info.visibleItemsInfo.filter { it.offset + it.size > top && it.offset < bottom }.mapNotNullTo(HashSet()) { it.key as? String }
        }
    }
    val deskHidden = ui.deskTasks.filter { it.inProgress && deskCardKey(it.taskId) !in visibleKeys && needCardKey(it.taskId) !in visibleKeys }
    val canScrollForward by remember { derivedStateOf { listState.canScrollForward } }
    val showScrollToBottom = ui.exchanges.isNotEmpty() && !followingTail && canScrollForward
    val scrollMarker = "${ui.conversationId}:${ui.exchanges.size}:${last?.steps?.size}:${last?.steers?.size}:${last?.status?.hashCode()}:${ui.blocked?.hashCode()}" +
        ":${callLog.size}:${callLog.lastOrNull()?.endMs}"
    val jump = pendingJump?.takeIf { it.conversationId == ui.conversationId }
    val highlightKey = cardFlash?.takeIf { it.conversationId == ui.conversationId }?.key ?: jumpHighlight
        ?.takeIf { it.conversationId == ui.conversationId }
        ?.let { chatTargetKey(ui.exchanges, it.target) }
    val openDeskTask: (String) -> Unit = { id ->
        val view = ui.deskTasks.firstOrNull { it.taskId == id }
        openDeskRun(id, view?.state ?: DeskTaskPhase.Done)
    }
    val jumpToTask: (String) -> Boolean = { taskId ->
        val key = if (taskId in desk.carded) deskCardKey(taskId) else needCardKey(taskId)
        val index = chatItemKeys(ui.exchanges, kept, setupRow, hasBlocked = ui.blocked != null, calls, needs, desk).indexOf(key)
        if (index < 0) false
        else {
            scrollToBottomJob?.cancel()
            followingTail = false
            val lower = -(listState.layoutInfo.viewportSize.height / 3)
            scope.launch { if (reduceMotion) listState.scrollToItem(index, lower) else listState.animateScrollToItem(index, lower) }
            cardFlash = CardFlash(ui.conversationId, key, System.nanoTime())
            true
        }
    }
    LaunchedEffect(scrollMarker, jump) {
        if (jump != null) {
            val keys = chatItemKeys(ui.exchanges, kept, setupRow, hasBlocked = ui.blocked != null, calls, needs, desk)
            val index = chatTargetKey(ui.exchanges, jump.target)?.let(keys::indexOf) ?: -1
            if (index >= 0) {
                previousScrollMarker = scrollMarker
                previousConversation = ui.conversationId
                scrollToBottomJob?.cancel()
                followingTail = false
                listState.scrollToItem(index)
                jumpHighlight = jump
                vm.consumeJump(jump)
                return@LaunchedEffect
            }
            vm.consumeJump(jump)
        }
        if (previousScrollMarker == scrollMarker) return@LaunchedEffect
        val firstEntry = previousScrollMarker == null
        val changedConversation = previousConversation != ui.conversationId
        previousScrollMarker = scrollMarker
        previousConversation = ui.conversationId
        if (changedConversation) {
            scrollToBottomJob?.cancel()
            followingTail = true
        }
        if (!firstEntry && !changedConversation && !followingTail) return@LaunchedEffect
        if (rowCount > 0) {
            if (firstEntry || changedConversation || reduceMotion) listState.scrollToItem(rowCount - 1)
            else listState.animateScrollToItem(rowCount - 1)
        }
    }
    val writing = !last?.draft.isNullOrEmpty()
    LaunchedEffect(stick, writing, followingTail) { if (writing && followingTail) stick.hold() }

    var lastComposerHeight by remember { mutableIntStateOf(composerHeight) }
    LaunchedEffect(composerHeight) {
        val grown = composerHeight - lastComposerHeight
        lastComposerHeight = composerHeight
        if (grown > 0 && followingTail && !listState.isScrollInProgress) listState.scrollBy(grown.toFloat())
    }

    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current

    val c = EzerTheme.colors
    
    var menu by remember { mutableStateOf<MessageTarget?>(null) }
    var queueActions by remember(ui.conversationId) { mutableStateOf<com.shlok.ezer.contracts.QueuedFollowUp?>(null) }
    
    var selecting by remember(ui.conversationId) { mutableStateOf<String?>(null) }
    
    val lift = remember { Animatable(0f) }
    val adaptive = LocalAdaptiveLayout.current
    val screenDocked = LocalOperationScreenDocked.current
    LaunchedEffect(adaptive) {
        menu = null
        lift.snapTo(0f)
    }
    LaunchedEffect(menu) {
        if (menu != null) {
            lift.animateTo(1f, EzerMotion.expressive(reduceMotion))
        }
    }
    LaunchedEffect(ui.pendingSharedDraft, ui.sharedDraft) {
        if (ui.pendingSharedDraft != null || ui.sharedDraft != null) {
            pendingExample = null
            fillTaskPrompt = null
            if (menu != null) {
                lift.snapTo(0f)
                menu = null
            }
        }
    }
    
    fun closeMenu(then: () -> Unit = {}) {
        then()
        scope.launch {
            lift.animateTo(0f, EzerMotion.quick(reduceMotion))
            menu = null
        }
    }
    val menuHost = remember(selecting) { MessageMenuHost(selecting) { menu = it } }
    val menuOpen = menu != null
    
    val emptyConversation = ui.exchanges.isEmpty() && ui.blocked == null && calls.isEmpty()
    PageBackground {
        CompositionLocalProvider(
            LocalMessageMenu provides menuHost,
            LocalResendEditedTurn provides { idx ->
                if (vm.editableTurn("u$idx") != null) { if (leavesNothing(ui.exchanges, idx)) vm.resendEditedTurn(idx, check) else confirmResendTurn = idx }
            },
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val sides = pageSides(maxWidth)
                LazyColumn(
                    Modifier.fillMaxSize().testTag("chat-list").fadeBehindButton(showScrollToBottom, composerHeight, reduceMotion).behindMenu(menuOpen) { lift.value }.voiceDim(voiceHolding, reduceMotion),
                    state = listState,
                    contentPadding = with(density) {
                        PaddingValues(
                            start = if (emptyConversation) 0.dp else sides, end = if (emptyConversation) 0.dp else sides,
                            top = topHeight.toDp() + 4.dp, bottom = composerHeight.toDp() + if (emptyConversation) 0.dp else 12.dp,
                        )
                    },
                ) {
                    if (emptyConversation) {
                        item("empty") {
                            EmptyState(ui.conversationId, Modifier.fillParentMaxHeight(), sides, reduceMotion = reduceMotion, fieldFocused = composerFocused, onPick = pickTask)
                        }
                    }
                    ui.exchanges.forEachIndexed { i, ex ->
                        callMarkRows(calls.before(i), highlightKey, reduceMotion)
                        timeMarkAt(ui.exchanges, i, calls)?.let { at -> item(timeMarkKey(i)) { TimeMarkLine(at, timeMarkKey(i)) } }
                        exchange(
                            i, ex, ui.conversationId, ui.takeoverStage, vm, reduceMotion, openRun, kept,
                            highlightKey = highlightKey,
                            gapAbove = turnGapAbove(ui.exchanges, i),
                            deskCards = desk.at(i), last = i == ui.exchanges.lastIndex,
                            onTaskDetail = openDeskTask,
                            taskTitle = if (ex.deskReply == null) directTitle(ui.exchanges, i, conversationTitle) else "",
                            via = viaShown(ui.exchanges, i),
                        )
                        if (setupRow == i) item("ps$i") { PhoneSetupLine(openPhoneSetup) }
                    }
                    previewRow(ui, vm, check)
                    trustRow(ui)
                    callMarkRows(calls.tail, highlightKey, reduceMotion)
                    deskNeedRows(ui.deskTasks.filter { it.taskId !in desk.carded }, highlightKey, reduceMotion, vm::answerDeskTask, vm::cancelDeskTask, vm)
                    if (setupRow == -1) item("phone-setup") { PhoneSetupLine(openPhoneSetup) }
                    ui.blocked?.let { problems ->
                        item("blocked") {
                            NeedCard(
                                S.chat.cannotStart,
                                S.chat.missing(parts = problems.joinToString(S.data.listSep) { problemTitle(it) }),
                            ) {
                                CardButton(S.design.okGotIt, onClick = vm::dismissBlocked)
                                CardButton(S.device.chatGoSettings, primary = true, onClick = { vm.dismissBlocked(); openSettings() })
                            }
                        }
                    }
                }
            }
        }

        ChatTopBar(
            menuOpen = menuOpen,
            liftProgress = { lift.value },
            showMenuButton = !adaptive.hasNavigation || screenDocked,
            othersRunning = others.isNotEmpty(), othersWaiting = vm.anotherChatWaits(ui.conversationId),
            title = conversationTitle?.takeIf { it.isNotBlank() && !emptyConversation },
            currentProject = currentProject,
            canExport = ui.conversationId != null && ui.exchanges.isNotEmpty(),
            onHeightChanged = { topHeight = it },
            onOpenDrawer = onOpenDrawer,
            onNewChat = { vm.newConversation() },
            onShowUsage = { showUsage = true },
            onVoiceCall = onVoiceCall,
            onRecords = { showRecords = true },
            onTasks = { showTasks = true },
            onCallSettings = openCallSettings,
            onExport = { showExport = true },
            onComputer = vm.offerToComputer(ui),
        )

        Composer(
            Modifier.align(Alignment.BottomCenter).behindMenu(menuOpen) { lift.value }.onSizeChanged { composerHeight = it.height },
            text = input,
            draftKey = ui.conversationId,
            onText = vm::input,
            mode = ui.composer,
            hasHistory = ui.exchanges.isNotEmpty(),
            onSend = { vm.submitComposer(check) { confirmEditSave = true } },
            onStop = { if (ui.deskTasks.any { it.inProgress }) ask(stopAllQuestion()) { vm.stopAll() } else vm.stopAll() },
            working = ui.deskTasks.any { it.inProgress } || ui.exchanges.any { it.deskReply != null && it.status == ExchangeStatus.Working },
            queued = ui.queued,
            onQueueActions = { queueActions = it },
            onCancelQueued = { id ->
                if (!vm.cancelQueued(id)) context.showNotice(S.chat.followUpAlreadyStarted)
            },
            onEditQueued = { id -> vm.editQueued(id)?.let { editRequest++ } },
            onStartQueued = vm::startQueued,
            onPlus = {
                focusManager.clearFocus()
                keyboardController?.hide()
                showPlus = true
            },
            attachBlocked = ui.attachEnabled && !ui.importing && vm.deskFor(ui.conversationId) == null && ui.composer != ComposerMode.Idle,
            attachments = ui.attachments,
            importing = ui.importing,
            rejected = ui.rejectedAttachments,
            overLimit = ui.overLimit,
            reduceMotion = reduceMotion,
            onRemove = vm::removeAttachment,
            onDismissRejected = vm::dismissRejected,
            onFieldFocusChanged = { composerFocused = it },
            quote = ui.quote,
            onRemoveQuote = vm::clearQuote,
            editing = ui.editing,
            onCancelEdit = leaveEdit,
            mainModel = ui.mainModel,
            onMainModel = { showMainModel = true }, approval = ui.approval, onApproval = { showApproval = true },
            onResetMainModel = { vm.chooseMainModel(null) },
            voice = voice,
            onVoiceText = { vm.input(HoldToTalk.join(vm.ui.value.input, it)) },
            onVoiceSend = { spoken -> vm.submitComposer(check, spoken) { confirmEditSave = true } },
            onPickSpeech = openSpeechModel,
            onOpenVoicePacks = openVoicePacks,
            steerTarget = null,
            onVoiceHolding = { voiceHolding = it; if (it) vm.stopSpeaking() },
            editRequest = editRequest,
            deskHidden = deskHidden,
            onTaskOpen = { if (!jumpToTask(it)) openDeskTask(it) },
            notice = { ModelSwitchNotice(switches, ui); ComputerNotice(vm, ui); ReadingNotice(vm) },
        )

        val composerBottomDp = with(density) { composerHeight.toDp() }
        ScrollToBottomButton(
            visible = showScrollToBottom,
            onClick = {
                if (rowCount <= 0) return@ScrollToBottomButton
                scrollToBottomJob?.cancel()
                followingTail = true
                scrollToBottomJob = scope.launch {
                    scrollingToBottom = true
                    try {
                        scrollListToBottom(listState, density, reduceMotion)
                        followingTail = listState.nearTail(tailThresholdPx)
                    } finally {
                        scrollingToBottom = false
                    }
                }
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .behindMenu(menuOpen) { lift.value }
                .voiceDim(voiceHolding, reduceMotion)
                .padding(bottom = composerBottomDp + 8.dp),
            reduceMotion = reduceMotion,
        )

        if (showMainModel) {
            MainModelSheet(
                ui = ui.mainModel,
                onPick = vm::chooseMainModel,
                onMore = openSettings,
                onDismiss = { showMainModel = false },
            )
        }
        if (showApproval) ApprovalSheet(ui.approval, onPick = vm::chooseApproval, onDismiss = { showApproval = false })
        if (showThinking) {
            ThinkingLevelDialog(ui = ui.mainModel, onPick = vm::chooseReasoningEffort, onDismiss = { showThinking = false })
        }
        if (showPlus) {
            ChatPlusSheet(
                selected = ui.attachments,
                canAttach = ui.attachEnabled,
                mainModel = ui.mainModel,
                onMainModel = { showPlus = false; showMainModel = true },
                onThinking = { showPlus = false; showThinking = true },
                approval = ui.approval, onApproval = { showPlus = false; showApproval = true },
                onDismiss = { showPlus = false },
                onPicked = { uris ->
                    vm.attach(uris, ui.conversationId)
                    showPlus = false
                },
                onToggle = vm::toggleAttachment,
                onFull = { context.showNotice(AttachCopy.FULL) },
                onDeviceFiles = {
                    showPlus = false
                    deviceBrowserConversation = vm.libraryTargetConversation()
                },
                onPaste = {
                    val pasted = readClipboardText(context)
                    if (pasted.isNullOrBlank()) {
                        context.showNotice(S.chat.plusClipboardEmpty)
                    } else {
                        showPlus = false
                        val now = vm.ui.value.input
                        vm.input(if (now.isEmpty()) pasted else now.trimEnd() + "\n" + pasted)
                        editRequest++
                    }
                },
                onTeach = if (ui.composer == ComposerMode.Idle) ({
                    showPlus = false
                    onOpenTeach(vm.ui.value.input.trim())
                }) else null,
                tasks = recommendedTasks,
                onPickTask = { showPlus = false; pickTask(it) },
                onPickSkill = { skill ->
                    showPlus = false
                    val prefix = S.chat.plusSkillDirective(display = skill.display)
                    vm.input(prefix + vm.ui.value.input)
                    editRequest++
                },
            )
        }

        ChatOverlaySheets(
            ui = ui,
            callLog = callLog,
            vm = vm,
            showUsage = showUsage,
            onDismissUsage = { showUsage = false },
            openUsage = openUsage,
            showExport = showExport,
            onDismissExport = { showExport = false },
            showRecords = showRecords,
            onDismissRecords = { showRecords = false },
            showTasks = showTasks,
            onDismissTasks = { showTasks = false },
            openDeskTask = openDeskTask,
        )

        if (!screenDocked) AgentPip(
            pip = pip,
            frame = frame, owner = ui.conversationId to deskPip?.taskId,
            webContent = webContent,
            pipInput = pipInputLive,
            soundOn = pipSoundOn.collectAsStateWithLifecycle().value,
            reduceMotion = reduceMotion,
            topInset = topHeight.toFloat(),
            bottomInset = composerHeight.toFloat(),
            onExpand = { if (deskPip != null) deskPipExpanded = deskPip.taskId else vm.expandPip() },
            onCollapse = { if (deskPip != null) deskPipExpanded = null else vm.collapsePip() },
            onClose = {
                if (deskPip != null) {
                    deskPipClosed = deskPipClosed + deskPip.taskId
                    deskPipExpanded = null
                } else vm.closePip()
                context.showNotice(S.chat.pipClosedHint)
            },
            onReopen = { if (deskPip != null) deskPipClosed = deskPipClosed - deskPip.taskId else vm.reopenPip() },
            onToggleSound = { if (deskPip != null) vm.togglePipSoundIn(deskPip.taskId) else vm.togglePipSound() },
            onAttention = {
                if (deskPip != null) {
                    deskPipExpanded = null
                    if (!jumpToTask(deskPip.taskId)) openDeskTask(deskPip.taskId)
                } else {
                    vm.attendPip()
                    val count = listState.layoutInfo.totalItemsCount
                    val after = (if (last?.files?.isNotEmpty() == true) 1 else 0) + (if (setupRow == ui.exchanges.lastIndex || setupRow == -1) 1 else 0)
                    val card = count - 1 - after
                    if (card >= 0) scope.launch { if (reduceMotion) listState.scrollToItem(card) else listState.animateScrollToItem(card) }
                }
            },
            label = pipLabel,
        )

        queueActions?.let { item ->
            ChatQueueActionSheet(
                item = item,
                vm = vm,
                context = context,
                resources = resources,
                onEditRequest = { editRequest++ },
                onDismiss = { queueActions = null },
            )
        }

        menu?.let { m ->
            ChatMessageMenuOverlay(
                menu = m,
                ui = ui,
                input = input,
                vm = vm,
                context = context,
                resources = resources,
                scope = scope,
                progress = { lift.value },
                hasRecommendations = recommendationStore != null,
                closeMenu = { then -> closeMenu(then) },
                onSaveTaskPrompt = { saveTaskPrompt = it },
                onSelect = { selecting = it },
                onEditRequest = { editRequest++ },
                onRetryFailures = { retryFailures = it },
            )
        }
    }

    ChatConfirmDialogs(
        vm = vm,
        ui = ui,
        check = check,
        retryFailures = retryFailures,
        onDismissRetryFailures = { retryFailures = null },
        confirmEditSave = confirmEditSave,
        onDismissConfirmEditSave = { confirmEditSave = false },
        confirmResendTurn = confirmResendTurn,
        onDismissConfirmResendTurn = { confirmResendTurn = null },
        pendingExample = pendingExample,
        onDismissPendingExample = { pendingExample = null },
    )

    saveTaskPrompt?.let { prompt ->
        recommendationStore?.let { store ->
            saveTaskDialog(store, prompt) { saveTaskPrompt = null }
        }
    }

    fillTaskPrompt?.let { prompt ->
        fillTaskDialog(fillTaskTitle, prompt, { fillTaskPrompt = null }) { filled ->
            fillTaskPrompt = null
            fillDraft(filled)
        }
    }
}
