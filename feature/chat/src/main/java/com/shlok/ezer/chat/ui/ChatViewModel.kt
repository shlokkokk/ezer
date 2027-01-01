package com.shlok.ezer.chat.ui

import kotlinx.coroutines.flow.Flow
import com.shlok.ezer.cap.sandbox.ImportResult
import com.shlok.ezer.cap.web.KeptPage
import com.shlok.ezer.chat.BranchCopyResult
import com.shlok.ezer.chat.BranchWorkspace
import com.shlok.ezer.chat.ChatReduce
import com.shlok.ezer.chat.ChatReduce.active
import com.shlok.ezer.chat.ChatReduce.reduce
import com.shlok.ezer.chat.ChatReduce.sizeLabel
import com.shlok.ezer.chat.ChatReduce.where
import com.shlok.ezer.chat.ChatReduce.withAttachments
import com.shlok.ezer.chat.ChatTarget
import com.shlok.ezer.chat.ConversationSettings
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.ConversationSummary
import com.shlok.ezer.chat.CurrentChat
import com.shlok.ezer.chat.DeleteBatch
import com.shlok.ezer.chat.DeleteImpact
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.Project
import com.shlok.ezer.chat.ProjectDeleteImpact
import com.shlok.ezer.chat.ProjectStore
import com.shlok.ezer.chat.SharedDraft
import com.shlok.ezer.chat.SharedDraftAttachment
import com.shlok.ezer.chat.SharedDraftStore
import com.shlok.ezer.chat.WorkspaceResolver
import com.shlok.ezer.contracts.AttachmentFailure
import com.shlok.ezer.contracts.QueuedFollowUp
import com.shlok.ezer.contracts.QueuedSource
import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.contracts.SteerNote
import com.shlok.ezer.contracts.SteerState
import com.shlok.ezer.contracts.TaskRunNotes
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.engine.memory.MemoryItem
import com.shlok.ezer.core.engine.memory.MemoryNote
import com.shlok.ezer.core.engine.skills.SkillNote
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.files.ui.LibraryAddPlan
import com.shlok.ezer.files.ui.LibraryAttachmentResult
import com.shlok.ezer.files.ui.LibraryFileHandle
import com.shlok.ezer.files.ui.LibraryMergeResult
import com.shlok.ezer.files.ui.LibraryStaged
import com.shlok.ezer.i18n.ToolLabels
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.takeover.Takeover
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ChatViewModel(
    internal val scope: CoroutineScope,
    taskState: StateFlow<TaskState>,
    internal val takeoverStage: StateFlow<Takeover.Stage>,
    internal val actions: TaskActions,
    internal val store: ConversationStore,
    
    internal val appLabel: (String) -> String = { it },
    
    internal val screenOpen: StateFlow<Boolean> = MutableStateFlow(false),
    
    internal val endedRunId: StateFlow<String?> = MutableStateFlow(null),
    
    internal val liveRunId: (conversationId: String) -> String? = { null },
    
    internal val endedRunIds: StateFlow<Map<String, String?>>? = null,
    
    internal val shownTask: StateFlow<Pair<String, TaskState>?> = MutableStateFlow(null),
    
    internal val activeConversations: StateFlow<List<String>> = MutableStateFlow(emptyList()),
    
    internal val runGoal: (String) -> String? = { null },

    /** Whether the task of this chat only looks whether a scheduled task may start. */
    internal val runChecks: (String) -> Boolean = { false },
    
    internal val runState: (String) -> StateFlow<TaskState>? = { null },
    
    internal val runStage: (String) -> StateFlow<Takeover.Stage>? = { null },
    
    /** What the task of this chat does, also when the task starts only after somebody looks. */
    internal val runActivities: (String) -> Flow<List<RunEvent.Activity>> = { flowOf(emptyList()) },
    
    internal val runOrigin: suspend (runId: String) -> String? = { null },
    
    internal val runNotes: StateFlow<Map<String, TaskRunNotes>> = MutableStateFlow(emptyMap()),
    internal val learning: LearningActions? = null,
    
    internal val memoryItems: StateFlow<List<MemoryItem>> = MutableStateFlow(emptyList()),
    
    internal val sandboxReady: StateFlow<Boolean> = MutableStateFlow(false),
    
    internal val sharedFiles: StateFlow<List<SharedFile>> = MutableStateFlow(emptyList()),
    
    internal val generatedAudios: StateFlow<List<com.shlok.ezer.core.agent.GeneratedAudio>> = MutableStateFlow(emptyList()),
    
    internal val generatedPhotos: StateFlow<List<com.shlok.ezer.core.agent.GeneratedPhoto>> = MutableStateFlow(emptyList()),
    
    internal val generatedVideos: StateFlow<List<com.shlok.ezer.core.agent.GeneratedVideo>> = MutableStateFlow(emptyList()),
    
    internal val generatedMiniApps: StateFlow<List<com.shlok.ezer.core.miniapp.MiniAppMark>> = MutableStateFlow(emptyList()),
    
    internal val importAttachments: suspend (conversationId: String, uris: List<String>) -> ImportResult = { _, _ -> ImportResult(emptyList(), emptyList()) },
    
    internal val describeAttachments: suspend (uris: List<String>) -> List<PendingAttachment> = { uris -> uris.map { PendingAttachment(it, it.substringAfterLast('/'), 0L) } },
    
    internal val toolLabels: ToolLabels = ToolLabels(),
    
    internal val activities: StateFlow<List<RunEvent.Activity>> = MutableStateFlow(emptyList()),
    
    internal val steers: StateFlow<List<SteerNote>> = MutableStateFlow(emptyList()),
    
    internal val ownerAnswer: (conversationId: String, text: String) -> Boolean = { _, _ -> false },
    
    private val followUps: StateFlow<List<QueuedFollowUp>> = MutableStateFlow(emptyList()),
    
    internal val summarizing: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    
    internal val clock: () -> Long = System::currentTimeMillis,
    
    internal val deletionImpact: (String) -> DeleteImpact = { DeleteImpact(runningTask = false, schedules = 0) },
    
    internal val removeConversation: suspend (String) -> Unit = {},
    
    val keptPage: StateFlow<KeptPage?> = MutableStateFlow(null),
    
    private val closeKept: () -> Unit = {},
    
    internal val branchWorkspace: BranchWorkspace? = null,
    
    internal val branchTitle: (String) -> String = { it },
    
    internal val sharedDrafts: SharedDraftStore? = null,
    internal val sharedDraftUri: (SharedDraftAttachment) -> String = { it.fileName },
    
    internal val io: CoroutineContext = Dispatchers.IO,
    
    internal val teaching: () -> Boolean = { false },
    internal val onTeachingBlocked: () -> Unit = {},
    
    private val speakText: suspend (String) -> Unit = {},
    /** Reads what the user asked to hear. */
    private val readText: suspend (String) -> Unit = speakText,
    private val stopVoice: () -> Unit = {},
    private val voicePlayback: StateFlow<com.shlok.ezer.voice.VoicePlayback> =
        MutableStateFlow(com.shlok.ezer.voice.VoicePlayback.Idle),
    private val voiceReady: StateFlow<Boolean> = MutableStateFlow(false),
    
    internal val autoRead: StateFlow<Boolean> = MutableStateFlow(false),
    
    private val playAudio: suspend (String, String) -> Unit = { _, _ -> },
    
    private val playVideo: suspend (String, String) -> Unit = { _, _ -> },
    
    private val videoPosterLoader: suspend (String, String) -> android.graphics.Bitmap? = { _, _ -> null },
    private val voiceFailed: (String) -> Unit = {},
    
    internal val projectStore: ProjectStore? = null,
    internal val projectDeletionImpact: (String) -> ProjectDeleteImpact = { ProjectDeleteImpact(0, 0, 0) },
    internal val removeProject: suspend (String) -> Unit = {},
    internal val workspaceResolver: WorkspaceResolver? = null,
    
    internal val mainModels: MainModelCatalog? = null,
    internal val handovers: com.shlok.ezer.core.engine.remote.Handovers? = null,
    internal val approvals: com.shlok.ezer.settings.ApprovalPrefs? = null,
    
    desk: DeskChatDeps? = null,
) {
    internal val session = ChatSession(this)
    internal val live = ChatLiveFollow(this, session)
    internal val chats = ChatConversationOps(this, session)
    internal val branching = ChatBranchOps(this, session)
    internal val attaching = ChatAttachmentOps(this, session)
    internal val drafting = ChatDraftOps(this, session)
    internal val sending = ChatSendOps(this, session)
    internal val noting = ChatNoteOps(this, session)
    internal val desking: ChatDesk? = desk?.let { ChatDesk(this, session, it) }

    
    internal fun deskFor(conversationId: String?): ChatDesk? = desking?.takeIf { it.handles(conversationId) }
    private var autoReadKey by session::autoReadKey
    private val _ui = session._ui
    private val _jump = session._jump
    private val drafts = session.drafts
    private val _deleted = session._deleted
    private val deleting = session.deleting
    private val _branchCopy = session._branchCopy
    private val _deleteBatch = session._deleteBatch

    
    val projects: StateFlow<List<Project>> = projectStore?.projects ?: MutableStateFlow(emptyList())
    private val _collapsedProjects = MutableStateFlow<Set<String>>(emptySet())
    val collapsedProjects: StateFlow<Set<String>> = _collapsedProjects.asStateFlow()

    fun toggleProjectCollapsed(projectId: String) {
        _collapsedProjects.update { if (projectId in it) it - projectId else it + projectId }
    }

    
    fun closeKeptPage() = closeKept()

    
    val voice: StateFlow<com.shlok.ezer.voice.VoicePlayback> get() = voicePlayback

    
    val canSpeak: StateFlow<Boolean> get() = voiceReady

    private val reader = ReadingAloud(scope, voicePlayback, stopVoice)
    internal val reading: StateFlow<ReadingAloud.Now?> get() = reader.now

    fun speak(text: String) = reader.start("", text, ::speechFailed, speakText)

    /** Reads the message [key] because the user asked for it, so a failure has to be [told]. */
    internal fun readAloud(key: String, text: String, told: () -> Unit) = reader.start(key, text, { speechFailed(it); told() }, readText)

    private fun speechFailed(e: Exception) = voiceFailed(S.taskEngine.error(reason = e.message ?: e.javaClass.simpleName))

    fun stopSpeaking() = reader.stop()

    
    fun playAudio(path: String) {
        val id = _ui.value.conversationId ?: return
        reader.forget()
        scope.launch { playAudio(id, path) }
    }

    
    fun playVideo(path: String, owner: String? = null) {
        val id = owner ?: _ui.value.conversationId ?: return
        scope.launch { playVideo.invoke(id, path) }
    }

    
    suspend fun loadVideoPoster(path: String, owner: String? = null): android.graphics.Bitmap? {
        val id = owner ?: _ui.value.conversationId ?: return null
        return videoPosterLoader(id, path)
    }

    val ui: StateFlow<ChatUi> = _ui.asStateFlow()
    val jump: StateFlow<ChatJump?> = _jump.asStateFlow()

    
    private val materializedMainChoices = mutableSetOf<String>()

    internal fun refreshMainModel() {
        refreshApproval()
        val catalog = mainModels
        if (catalog == null) {
            _ui.update { it.copy(mainModel = MainModelUi()) }
            return
        }
        val id = _ui.value.conversationId
        val chosen = chatSettings(id)
        val saved = chosen?.main
        val usable = catalog.usable(saved)
        val effort = chosen?.effort
        val global = catalog.globalLabel()
        val options = catalog.options()
        val model = MainModelUi(
            available = global != null || options.isNotEmpty() || usable != null,
            override = saved,
            label = if (saved != null && usable != null) catalog.label(usable) else global,
            group = usable?.let(catalog::isGroup) == true,
            fallback = saved != null && usable == null,
            globalLabel = global,
            options = options,
            effort = effort,
            globalEffort = catalog.globalReasoningEffort(),
            efforts = catalog.reasoningLevels(usable),
        )
        _ui.update { it.copy(mainModel = model) }
    }

    
    /** What this chat chose for itself, also before its first message is saved. */
    internal fun chatSettings(id: String?): ConversationSettings? = when {
        store.hasPendingMainChoice(id) -> store.pendingSettings(id)
        id != null && (id in materializedMainChoices || store.exists(id)) -> runCatching { store.settings(id) }.getOrNull()
        else -> null
    }

    
    fun chooseMainModel(choice: ModelChoice?) {
        val catalog = mainModels ?: return
        if (choice != null && catalog.usable(choice) == null) return
        val id = _ui.value.conversationId
        updateSettings { it.copy(main = choice) }
    }

    
    fun chooseReasoningEffort(effort: String?) {
        if (mainModels == null) return
        updateSettings { it.copy(effort = effort) }
    }

    internal fun updateSettings(change: (ConversationSettings) -> ConversationSettings) {
        val id = _ui.value.conversationId
        if (id != null && (id in materializedMainChoices || store.exists(id))) {
            if (!store.setSettings(id, change(store.settings(id)))) return
            store.clearPendingMainChoice(id)
        } else {
            store.setPendingSettings(id, change(store.pendingSettings(id) ?: ConversationSettings()))
        }
        refreshMainModel()
    }

    
    internal fun effectiveMainModelChoice(id: String?): ModelChoice? =
        if (store.hasPendingMainChoice(id)) store.pendingMainChoice(id)
        else id?.let { runCatching { store.settings(it).main }.getOrNull() }

    
    internal fun bindPendingMainModel(id: String) = store.movePendingMainChoice(null, id)

    internal fun unbindPendingMainModel(id: String) = store.movePendingMainChoice(id, null)

    internal fun flushPendingMainModel(id: String) {
        if (!store.hasPendingMainChoice(id)) return
        val pending = store.pendingSettings(id) ?: return
        if (store.setSettings(id, pending)) {
            store.clearPendingMainChoice(id)
            materializedMainChoices += id
        }
    }

    internal fun clearUnnumberedMainChoice() = store.clearPendingMainChoice(null)

    
    val draftConversations = combine(drafts, _ui) { saved, current ->
        val all = saved + listOfNotNull(current.conversationId?.let { it to current.draft() }).toMap()
        all.filterValues { it.hasContent }.map { (id, draft) ->
            ConversationSummary(id,
                ChatCopy.plainTitle(draft.input).takeIf { it.isNotBlank() }
                    ?: draft.attachments.firstOrNull()?.name ?: S.design.chatNew, 0L,
                projectId = session.projectFor(id) ?: draft.projectId)
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val deleted: StateFlow<Set<String>> = _deleted.asStateFlow()
    val branchCopy: StateFlow<BranchCopyResult?> = _branchCopy.asStateFlow()

    
    val runningByShown: StateFlow<Map<String, List<String>>> = activeConversations.map { active ->
        active.groupBy(store::shownConversation)
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** The chats with a task that stands still until the user answers, allows or does something. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val waitingChats: StateFlow<Set<String>> = runningByShown.flatMapLatest { byShown ->
        val flows = byShown.flatMap { (shown, tasks) -> tasks.mapNotNull { task -> runState(task)?.map { state -> shown.takeIf { state.waitsForUser } } } }
        if (flows.isEmpty()) flowOf(emptySet()) else combine(flows) { it.filterNotNull().toSet() }
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    val otherRunning: StateFlow<List<String>> = combine(runningByShown, _ui.map { it.conversationId }.distinctUntilChanged()) { byShown, current ->
        byShown.keys.filter { it != current }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    init {
        scope.launch { shownTask.collect { t -> if (t != null) live.onShown(t.first, t.second) } }
        scope.launch {
            combine(followUps, _ui) { list, ui ->
                val id = ui.conversationId
                if (id == null) emptyList() else list.filter {
                    it.conversationId == id && !it.claimed && it.source == QueuedSource.Explicit
                }
            }.collect { queued -> _ui.update { if (it.queued == queued) it else it.copy(queued = queued) } }
        }
        scope.launch {
            store.changes.collect { id ->
                if (id == _ui.value.conversationId) {
                    var seen: Int
                    // What was shown while this was read is newer, so it is read again.
                    do {
                        seen = live.syncs
                        val read = kotlinx.coroutines.withContext(io) { session.savedRecords(id) }
                        if (seen == live.syncs && id == _ui.value.conversationId) live.syncSaved(id, session.saved(read))
                        else seen = -1
                    } while (seen < 0 && id == _ui.value.conversationId)
                    if (id == _ui.value.conversationId) {
                        refreshMainModel()
                    }
                }
                if (id in _deleted.value && id !in deleting && store.turns(id).isNotEmpty()) _deleted.update { it - id }
            }
        }
        scope.launch {
            takeoverStage.collect { s -> if (session.ownTask()) _ui.update { it.copy(takeoverStage = s) } }
        }
        scope.launch { screenOpen.collect { if (it && session.ownTask()) live.onScreenOpened() } }
        scope.launch { sandboxReady.collect { r -> _ui.update { it.copy(attachEnabled = r) } } }
        scope.launch { sharedFiles.collect { if (session.ownTask()) live.onSharedFiles(it) } }
        scope.launch { autoRead.collect { if (!it) autoReadKey = null } }
        scope.launch { generatedAudios.collect { if (session.ownTask()) live.onAudios(it) } }
        scope.launch { generatedPhotos.collect { if (session.ownTask()) live.onPhotos(it) } }
        scope.launch { generatedVideos.collect { if (session.ownTask()) live.onVideos(it) } }
        scope.launch { generatedMiniApps.collect { if (session.ownTask()) live.onMiniApps(it) } }
        scope.launch { runNotes.collect { notes -> _ui.update { ui -> ui.copy(exchanges = ui.exchanges.map { session.withNotes(it, notes) }) } } }
        scope.launch { activities.collect { if (session.ownTask()) live.onActivities(it) } }
        scope.launch { steers.collect { if (session.ownTask()) live.onSteers(it) } }
        scope.launch { activeConversations.collect { live.fillGoal() } }
        scope.launch { summarizing.collect { set -> _ui.update { ui -> ui.copy(exchanges = ui.exchanges.map { session.withSummarizing(it, set) }) } } }
        mainModels?.let { catalog -> scope.launch { catalog.changes.collect { refreshMainModel() } } }
        approvals?.let { prefs -> scope.launch { prefs.changes().collect { refreshApproval() } } }
        sharedDrafts?.readAll()?.forEach { draft ->
            drafts.update { it + (draft.conversationId to ComposerDraft(input = draft.text,
                attachments = session.sharedAttachments(draft), sharedDraft = draft)) }
        }
        desking?.start()
        val current = store.currentChat() as? CurrentChat.Open
        val pending = sharedDrafts?.readPending()?.takeIf { current != null && it.conversationId == current.id }
        if (current != null && (current.id in drafts.value || pending != null)) {
            _ui.value = session.restoreDraft(_ui.value.rebuildForConversation(conversationId = current.id, exchanges = session.saved(current.id)))
                .copy(pendingSharedDraft = pending)
        }
        refreshMainModel()
    }

    val deleteBatch: StateFlow<DeleteBatch?> = _deleteBatch.asStateFlow()

    
    fun livePlace(ex: Exchange): String? =
        ex.activities.lastOrNull { !it.target.isNullOrBlank() }?.target?.let { where(it, appLabel) }

    
    fun runningGoal(conversationId: String): String? = runGoal(conversationId)

    // ChatSession
    fun busy() = session.busy()

    // ChatLiveFollow
    fun refresh() = live.refresh()

    // ChatConversationOps
    fun switchTo(conversationId: String) = chats.switchTo(conversationId)
    fun openConversationAt(id: String, target: ChatTarget) = chats.openConversationAt(id, target)

    
    fun calls(conversationId: String?): kotlinx.coroutines.flow.Flow<List<com.shlok.ezer.chat.ConversationCall>> =
        conversationId?.let(store::observeCalls) ?: kotlinx.coroutines.flow.flowOf(emptyList())
    
    suspend fun deskTaskTitles(ids: List<String>): Map<String, String> =
        kotlinx.coroutines.withContext(io) { ids.mapNotNull { id -> store.title(id)?.let { id to it } }.toMap() }
    fun consumeJump(jump: ChatJump) = chats.consumeJump(jump)
    fun createProject(name: String): Result<Project>? = chats.createProject(name)
    fun renameProject(projectId: String, name: String): Result<Project>? = chats.renameProject(projectId, name)
    fun projectDeleteImpact(projectId: String): ProjectDeleteImpact = chats.projectDeleteImpact(projectId)
    fun deleteProject(projectId: String) = chats.deleteProject(projectId)
    fun openConversation(id: String) = chats.openConversation(id)

    fun openRequested(id: String): Boolean = chats.openRequested(id)
    fun newConversation(projectId: String? = null) = chats.newConversation(projectId)

    /** Set until the input box has opened the keyboard. */
    val writeNow = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** A chat that is still empty is used again. */
    fun newChatToWriteIn() {
        if (ui.value.exchanges.isNotEmpty()) newConversation()
        writeNow.value = true
    }
    fun currentRunning(): Boolean = chats.currentRunning()
    fun deleteImpact(id: String): DeleteImpact = chats.deleteImpact(id)
    fun deleteConversation(id: String) = chats.deleteConversation(id)
    fun clearDeleteBatch() = chats.clearDeleteBatch()
    fun deleteConversations(ids: Collection<String>) = chats.deleteConversations(ids)
    fun renameConversation(id: String, title: String) = chats.renameConversation(id, title)
    fun setPinned(id: String, pinned: Boolean) = chats.setPinned(id, pinned)
    fun archiveConversation(id: String): Boolean = chats.archiveConversation(id)
    fun unarchiveConversation(id: String) = chats.unarchiveConversation(id)
    fun unarchiveConversations(ids: Collection<String>) = chats.unarchiveConversations(ids)
    fun archiveConversations(ids: Collection<String>): Int = chats.archiveConversations(ids)

    // ChatBranchOps
    fun branchTurn(key: String): Int? = branching.branchTurn(key)
    fun retryTurn(key: String): Int? = branching.retryTurn(key)
    fun clearBranchCopy() = branching.clearBranchCopy()
    suspend fun branchFrom(throughTurn: Int): String? = branching.branchFrom(throughTurn)
    suspend fun branchBefore(turn: Int): BranchRetry? = branching.branchBefore(turn)

    // ChatAttachmentOps
    fun attach(uris: List<String>, conversationId: String? = _ui.value.conversationId) = attaching.attach(uris, conversationId)
    internal fun importDeviceAttachments(conversationId: String, paths: List<String>, copy: suspend (String, String) -> com.shlok.ezer.core.workspace.DeviceFileImport) = attaching.importDeviceAttachments(conversationId, paths, copy)
    fun libraryTargetConversation(): String = attaching.libraryTargetConversation()

    
    fun claimConversation(): String = session.draftConversation()
    fun planLibraryAttachments(conversationId: String, sources: List<LibraryFileHandle>): LibraryAddPlan? = attaching.planLibraryAttachments(conversationId, sources)
    fun addLibraryAttachments(conversationId: String, items: List<LibraryStaged>, overLimit: Int = 0): LibraryMergeResult = attaching.addLibraryAttachments(conversationId, items, overLimit)
    fun addLibraryAttachment(conversationId: String, item: PendingAttachment, source: LibraryFileHandle? = null, release: () -> Unit = {}): LibraryAttachmentResult = attaching.addLibraryAttachment(conversationId, item, source, release)
    fun toggleAttachment(item: PendingAttachment): Boolean = attaching.toggleAttachment(item)
    fun removeAttachment(uri: String) = attaching.removeAttachment(uri)
    fun dismissRejected() = attaching.dismissRejected()

    // ChatDraftOps
    fun withDrafts(history: List<ConversationSummary>): List<ConversationSummary> = drafting.withDrafts(history)
    fun input(text: String) = drafting.input(text)
    internal fun saveDraftTexts(): List<String> = drafting.saveDraftTexts()
    internal fun restoreDraftTexts(saved: List<String>) = drafting.restoreDraftTexts(saved)
    fun startWith(text: String): Boolean = drafting.startWith(text)
    fun openSharedDraft(
        prepared: SharedDraft,
        inCurrentConversation: Boolean = false,
        rejected: List<AttachmentFailure> = emptyList(),
        overLimit: Int = 0,
    ): Boolean = drafting.openSharedDraft(prepared, inCurrentConversation, rejected, overLimit)
    fun confirmPendingSharedDraft(): Boolean = drafting.confirmPendingSharedDraft()
    fun cancelPendingSharedDraft() = drafting.cancelPendingSharedDraft()

    // ChatSendOps
    fun quote(from: QuoteMessage.From, text: String) = sending.quote(from, text)
    fun clearQuote() = sending.clearQuote()
    fun send(text: String, check: Prerequisites.Check): Boolean = sending.send(text, check)
    fun startQueued() = sending.startQueued()
    fun cancelQueued(id: String): Boolean = sending.cancelQueued(id)
    fun editQueued(id: String): String? = sending.editQueued(id)
    fun withdrawSteer(messageId: String): Boolean = sending.withdrawSteer(messageId)
    fun editSteer(messageId: String): String? = sending.editSteer(messageId)
    fun editableTurn(key: String): Int? = sending.editableTurn(key)
    fun startEditMessage(turnIndex: Int): Boolean = sending.startEditMessage(turnIndex)
    fun cancelEditMessage() = sending.cancelEditMessage()
    fun hasPendingEditChanges(): Boolean = sending.hasPendingEditChanges()
    fun saveEditOnly(): Boolean = sending.saveEditOnly()
    fun saveEditAndResend(check: Prerequisites.Check): Boolean = sending.saveEditAndResend(check)
    fun resendEditedTurn(turnIndex: Int, check: Prerequisites.Check): Boolean = sending.resendEditedTurn(turnIndex, check)
    fun dismissBlocked() = sending.dismissBlocked()
    fun cancel() = sending.cancel()

    /** Stops everything at work for this chat, also when another chat is on the screen. */
    fun stopIn(id: String) = if (id == _ui.value.conversationId) {
        sending.cancel()
        desking?.stopAll()
    } else runningByShown.value[id].orEmpty().forEach(actions::cancelIn)
    fun resume() = sending.resume()
    fun takeOver() = sending.takeOver()
    fun handBack() = sending.handBack()
    fun finishedMyself() = sending.finishedMyself()
    fun skip() = sending.skip()
    fun answer(text: String) = sending.answer(text)
    fun approve(key: Int) = sending.approve(key)
    fun approveForTask(key: Int) = sending.approveForTask(key)
    fun decline(key: Int) = sending.decline(key)
    fun expandPip() = sending.expandPip()
    fun attendPip() = sending.attendPip()
    fun collapsePip() = sending.collapsePip()
    fun closePip() = sending.closePip()
    fun reopenPip() = sending.reopenPip()
    fun togglePipSound() = sending.togglePipSound()

    
    fun showDeskScreen(taskId: String) = actions.show(taskId)

    
    fun togglePipSoundIn(taskId: String) = actions.togglePipSoundIn(taskId)

    // ChatDesk
    
    fun pageShown(shown: Boolean) { desking?.pageShown(shown) }

    
    fun answerDeskTask(taskId: String, words: String) { desking?.answer(taskId, words) }

    
    fun stopAll() {
        if (ui.value.composer != ComposerMode.Idle) cancel()
        desking?.stopAll()
    }

    
    fun cancelDeskTask(taskId: String) { desking?.cancel(taskId) }

    
    internal fun deskNeedOps(taskId: String) = NeedOps(
        cancel = { cancelDeskTask(taskId) }, resume = { actions.resumeIn(taskId) }, takeOver = { actions.takeOverIn(taskId) },
        handBack = { actions.handBackIn(taskId) }, finishedMyself = { actions.finishedMyselfIn(taskId) }, skip = { actions.skipIn(taskId) },
        approve = { actions.approveIn(taskId, it) }, decline = { actions.declineIn(taskId, it) },
        approveForTask = { actions.approveForTaskIn(taskId, it) },
    )

    // ChatNoteOps
    fun noteText(note: MemoryNote): String = noting.noteText(note)
    fun undoNote(runId: String, note: MemoryNote) = noting.undoNote(runId, note)
    fun usedMemoryTexts(ids: List<String>): List<String> = noting.usedMemoryTexts(ids)
    fun viewSkill(note: SkillNote) = noting.viewSkill(note)
    fun restoreSkill(runId: String, note: SkillNote) = noting.restoreSkill(runId, note)
    fun deleteSkill(runId: String, note: SkillNote) = noting.deleteSkill(runId, note)

    interface Owner {
        val chat: ChatViewModel
    }

    companion object {
        fun of(context: android.content.Context): ChatViewModel = (context.applicationContext as? Owner)?.chat
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement ChatViewModel.Owner")

        const val DONE_LINGER_MS = 3_000L

        internal fun reduce(ex: Exchange, s: TaskState, appLabel: (String) -> String = { it }, toolLabel: (String) -> String = { it }): Exchange =
            ChatReduce.reduce(ex, s, appLabel, toolLabel)

        internal fun withAttachments(text: String, files: List<Pair<String, Long>>): String = ChatReduce.withAttachments(text, files)

        fun sizeLabel(bytes: Long): String = ChatReduce.sizeLabel(bytes)
    }
}
