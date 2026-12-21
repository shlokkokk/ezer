package com.shlok.ezer.task

import com.shlok.ezer.diag.EzerLog
import android.graphics.Bitmap
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import com.shlok.ezer.BuildConfig
import com.shlok.ezer.EzerApp
import com.shlok.ezer.R
import com.shlok.ezer.browser.UserBrowser
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.cap.phone.display.AgentDisplay
import com.shlok.ezer.cap.phone.display.PhoneViewport
import com.shlok.ezer.cap.phone.display.PipInput
import com.shlok.ezer.cap.phone.display.phoneViewport
import com.shlok.ezer.cap.sandbox.AndroidSandbox
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.cap.sandbox.SandboxState
import com.shlok.ezer.cap.sandbox.WorkspaceKey
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.cap.sandbox.SharedFile
import com.shlok.ezer.chat.WorkspaceResolver
import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.agent.AgentLoop
import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.JudgedOutcome
import com.shlok.ezer.core.agent.LearnGate
import com.shlok.ezer.core.agent.NoticeTurn
import com.shlok.ezer.core.agent.OutcomeJudge
import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.StopSummary
import com.shlok.ezer.core.agent.TaskStages
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.assembly.toolDispatcher
import com.shlok.ezer.core.miniapp.PageValues
import com.shlok.ezer.core.run.ChildAgentRunner
import com.shlok.ezer.core.model.ModelSession
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.run.ResourceScope
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.ManualControl
import com.shlok.ezer.core.run.RunInbox
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.model.usage.PriceBook
import com.shlok.ezer.core.model.usage.RunUsageTally
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.memory.MemoryRuntime
import com.shlok.ezer.record.RunHandle
import com.shlok.ezer.knowledge.FileRouteStore
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.imageModel
import com.shlok.ezer.settings.ttsModel
import com.shlok.ezer.settings.videoModel
import com.shlok.ezer.takeover.Takeover
import com.shlok.ezer.voice.model.settingsProtocol
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun restorePipSound(takeover: Takeover?, restorePhone: () -> Unit) {
    if (takeover?.unmute() != true) restorePhone()
}

internal fun mutePipSound(takeover: Takeover?, mutePhone: () -> Unit) {
    if (takeover?.muteBack() != true) mutePhone()
}

/** Resolve file-transcription exposure when phone tools are assembled; a stale voice selection only removes this tool. */
internal fun taskTranscribePort(
    run: com.shlok.ezer.core.run.RunProvenance,
    stt: com.shlok.ezer.voice.model.SttSelectionController,
    legacyPort: () -> com.shlok.ezer.core.cap.transcribe.TranscribePort?,
    migratedPort: () -> com.shlok.ezer.core.cap.transcribe.TranscribePort,
): com.shlok.ezer.core.cap.transcribe.TranscribePort? {
    if (!OriginCapabilities.of(run).media) return null
    if (!stt.migrated) return legacyPort()
    return try {
        if (stt.batchModel() == null) null else migratedPort()
    } catch (_: com.shlok.ezer.voice.model.VoiceModelError) {
        null
    }
}

private val priceBook by lazy { PriceBook(ProviderStore.modelHttp) }

class TaskRun(
    val conversationId: String,
    val goal: String,
    internal val service: TaskService,
    private val scope: CoroutineScope,
    val slot: Int = 0,
) : ScreenControl {
    override val manualControl = ManualControl { (pipInput.value as? PipInputImpl)?.cancelActiveTouch() }
    internal data class ManualTarget(val port: com.shlok.ezer.core.screen.uistate.ScreenPort, val identity: String, val width: Int, val height: Int, val inputWidth: Int, val inputHeight: Int)
    private var manualTarget: ManualTarget? = null
    internal var manualTargetNow: (suspend () -> ManualTarget?)? = null

    
    override suspend fun beginScreenControl(): Boolean = beginScreenControl(ManualControl.Session())

    internal suspend fun beginScreenControl(session: ManualControl.Session): Boolean {
        if (stopPressed || job?.isActive != true || !manualControl.begin(session = session)) return false
        return try {
            val ready = manualControl.userInput(session) {
                val target = manualTargetNow?.invoke() ?: return@userInput false
                manualTarget = target
                true
            } == true
            if (ready) loop?.state?.value?.let(::publish) else endScreenControl(session)
            ready
        } catch (e: CancellationException) {
            withContext(NonCancellable) { endScreenControl(session) }
            throw e
        } catch (_: Exception) {
            endScreenControl(session)
            false
        }
    }

    private suspend fun endScreenControl(session: ManualControl.Session? = null): Boolean {
        var released = false
        manualControl.end(session) {
            manualTarget = null
            released = manualControl.state.value == ManualControl.State.Manual
            true
        }
        loop?.state?.value?.let(::publish)
        return released
    }

    override suspend fun continueAfterScreenControl() {
        val waitingTakeover = takeover?.stage?.value == Takeover.Stage.Waiting
        endScreenControl()
        if (waitingTakeover) takeover?.handBack()
    }

    
    internal fun continueAfterPipControl(): Deferred<Unit> {
        val session = manualControl.currentSession
        val waiting = takeover?.takeIf { it.stage.value == Takeover.Stage.Waiting }
        val waitKey = waiting?.waitKey
        return scope.async {
            if (session != null && endScreenControl(session)) waiting?.handBack(waitKey)
        }
    }

    
    internal fun releaseScreenControl(session: ManualControl.Session) {
        scope.launch { endScreenControl(session) }
    }

    internal suspend fun pipTargetReady(displayId: Int): Boolean {
        val target = manualTarget ?: return false
        val current = manualTargetNow?.invoke() ?: return false
        return current.identity == "phone:$displayId" && current.identity == target.identity &&
            current.inputWidth == target.inputWidth && current.inputHeight == target.inputHeight
    }

    private suspend fun manualInput(width: Int, height: Int, act: suspend (ManualTarget) -> com.shlok.ezer.core.screen.uistate.ActionResult): Boolean {
        val version = manualControl.version
        return manualControl.userInput {
            if (manualControl.version != version) return@userInput false
            val current = manualTargetNow?.invoke() ?: return@userInput false
            val target = manualTarget ?: return@userInput false
            if (target.identity != current.identity || width != current.width || height != current.height ||
                target.width != width || target.height != height || target.inputWidth != current.inputWidth || target.inputHeight != current.inputHeight) return@userInput false
            try { target.port.checkAppAccess(); act(target) is com.shlok.ezer.core.screen.uistate.ActionResult.Ok }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { false }
        } ?: false
    }

    @Volatile internal var activePhoneDisplay: AgentDisplay? = null
    private var appliedViewport: Pair<Int, PhoneViewport>? = null

    override suspend fun resizeScreen(width: Int, height: Int): Boolean {
        if (width < 64 || height < 64 || job?.isActive != true) return false
        if (runState._webOpen.value) return false
        val display = activePhoneDisplay ?: return false
        val viewport = phoneViewport(width, height, service.resources.displayMetrics.densityDpi)
        if (appliedViewport == (display.displayId to viewport)) return true
        return manualControl.reconfigure {
            withContext(NonCancellable) {
                if (runState._webOpen.value || job?.isActive != true || activePhoneDisplay !== display || takeover?.handedOver == true) return@withContext false
                if (!display.resize(viewport.width, viewport.height, viewport.dpi)) return@withContext false
                appliedViewport = display.displayId to viewport
                manualTarget = manualTarget?.takeIf { it.identity == "phone:${display.displayId}" }?.copy(
                    width = display.previewWidth, height = display.previewHeight, inputWidth = display.width, inputHeight = display.height)
                withTimeoutOrNull(2_000) { display.frames.filterNotNull().first() }
                true
            }
        }
    }

    override suspend fun touchScreen(width: Int, height: Int, x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long, swipe: Boolean): Boolean {
        if (width <= 0 || height <= 0 || x1 !in 0 until width || x2 !in 0 until width || y1 !in 0 until height || y2 !in 0 until height) return false
        return manualInput(width, height) { target ->
            val start = controlPoint(x1, y1, width, height, target.inputWidth, target.inputHeight)
            val end = controlPoint(x2, y2, width, height, target.inputWidth, target.inputHeight)
            if (swipe) target.port.swipe(start.first, start.second, end.first, end.second, durationMs.coerceIn(50, 2_000))
            else target.port.tapXY(start.first, start.second)
        }
    }

    override suspend fun screenBack(width: Int, height: Int) = manualInput(width, height) { it.port.back() }
    override suspend fun screenText(width: Int, height: Int, text: String) = manualInput(width, height) { it.port.typeText(null, null, text) }
    internal val chipStages = TaskStages {
        try { service.refreshNotifications(this) } catch (e: RuntimeException) {
            // The action already ran. A notification failure must never turn it into a failed tool call.
            EzerLog.w(TAG, "could not refresh stage notification", e)
        }
    }
    internal var provenance = RunProvenance()
    
    @Volatile internal var conversationEpoch: Long = 0L
    internal var triggerWindowKey: String? = null
    internal var triggerActionGoal: String? = null
    
    internal var triggerCondition: String? = null
    internal var preauthorizedCallNumber: String? = null
    
    internal var miniappScope: String? = null
    
    internal var miniappFeed: String? = null
    
    internal var feedTitle: String? = null
    
    internal val shownGoal: String get() = triggerCondition ?: feedTitle ?: PageValues.plain(goal)
    internal var triggerThreadId: String? = null
    internal var mcpExternalId: String? = null
    
    internal var brief: String? = null
    internal var channelPeer: ChannelPeer? = null
    
    @Volatile internal var askThread: String? = null
    
    @Volatile internal var guest = false
    internal var channelMessageId: String? = null
    
    @Volatile internal var resultReadyAtMs = 0L
        private set
    internal val conditionCheck get() = triggerActionGoal != null
    @Volatile internal var children: ChildAgentRunner? = null
    
    @Volatile internal var mcpConnections: com.shlok.ezer.settings.McpConnections? = null

    
    internal fun mcpEndpoints(): List<com.shlok.ezer.core.cap.mcp.McpConnection> = buildList {
        mcpConnections?.let { addAll(it.connections) }
    }
    
    internal val workspaceKey: WorkspaceKey by lazy { WorkspaceResolver.resolveFor(service, conversationId) }

    
    
    internal val env = TaskEnvironment.of(service)
    
    internal val session = ModelSession.of(conversationId)
    
    @Volatile internal var modelSnapshot: TaskModelSnapshot? = null
        private set
    
    internal val phoneServices = PhoneServices.of(service)
    internal val memoryRuntime = MemoryRuntime.of(service)
    internal val routeStore = FileRouteStore.shared(service)
    internal val recovery = TaskRecovery.of(service)

    
    internal val runState = TaskRunState(service, conversationId, env) { service.taskState.shownRun === this }

    
    override val key: String = UUID.randomUUID().toString()
    internal val inbox = RunInbox()
    
    private val steerCoordinator = SteerCoordinator(
        service, conversationId, runState, inbox,
        loop = { loop }, stopPressed = { stopPressed }, mcpExternalId = { mcpExternalId },
    )
    
    private val runControl = TaskRunControl(
        service, conversationId, scope, runState, inbox,
        loop = { loop }, gate = { gate }, takeover = { takeover },
        children = { children }, job = { job },
        cancelRequested = { cancelRequested }, setCancelRequested = { cancelRequested = it },
        shownRef = { service.taskState.shownRun === this },
        publish = ::publish,
        key = key,
        setStopPressed = { stopPressed = it },
    )
    
    private val runTeardown = RunTeardown(
        service, conversationId, goal, runState,
        kit = { kit }, env = env, memoryRuntime = memoryRuntime, snapshot = { modelSnapshot },
        routeStore = routeStore,
        noticeTainted = { noticeTainted }, provenance = { provenance },
    )
    
    internal val phoneRuntime = PhoneRuntime(
        service, conversationId, scope, runState,
        publish = ::publish,
        phone = { phone }, takeover = { takeover }, gate = { gate },
        handoverRef = { handoverRef }, sideScope = { sideScope }, sandbox = { sandbox },
        setMuteFailedFor = { muteFailedFor = it },
        workspaceKey = { workspaceKey },
    )

    val state: StateFlow<TaskState> get() = runState.state
    val runId: StateFlow<String?> get() = runState.runId
    
    val sharedFiles: StateFlow<List<SharedFile>> get() = runState.sharedFiles
    
    val audios: StateFlow<List<com.shlok.ezer.core.agent.GeneratedAudio>> get() = runState.audios
    
    val photos: StateFlow<List<com.shlok.ezer.core.agent.GeneratedPhoto>> get() = runState.photos
    val videos: StateFlow<List<com.shlok.ezer.core.agent.GeneratedVideo>> get() = runState.videos
    val miniapps: StateFlow<List<com.shlok.ezer.core.miniapp.MiniAppMark>> get() = runState.miniapps
    val takeoverStage: StateFlow<Takeover.Stage> get() = runState.takeoverStage
    val frames: StateFlow<Bitmap?> get() = runState.frames
    
    val phoneFrames: StateFlow<Bitmap?> get() = runState.phoneFrames
    
    val activities: StateFlow<List<RunEvent.Activity>> get() = runState.activities
    
    val displayId: StateFlow<Int> get() = runState.displayId
    
    val pipInput: StateFlow<PipInput?> get() = runState.pipInput
    
    val pipSoundOn: StateFlow<Boolean> get() = runState.pipSoundOn
    
    val webOpen: StateFlow<Boolean> get() = runState.webOpen
    
    val steers: StateFlow<List<SteerNote>> get() = runState.steers

    
    fun show() = synchronized(service.taskState.shownLock) {
        service.taskState.shownRun = this
        runState.copyOut()
    }

    
    @Volatile var job: Job? = null
        internal set(v) {
            field = v
            if (cancelRequested) v?.cancel()
        }
    @Volatile private var cancelRequested = false
    
    @Volatile internal var stopPressed = false
    @Volatile internal var loop: AgentLoop? = null
    val activeAsk: Delivery.Ask? get() = runControl.activeAsk
    @Volatile internal var gate: TaskGate? = null
    @Volatile var takeover: Takeover? = null
        internal set
    @Volatile var muteFailedFor: String? = null
        private set
    @Volatile private var awake: KeepAwake? = null
    
    @Volatile internal var wakeHandoff: WakeLockPort? = null
    
    @Volatile var shellDied = false
        internal set
    
    @Volatile internal var phone: PhoneSide? = null

    fun cancel() {
        runControl.cancel()
        if (manualControl.state.value != com.shlok.ezer.core.run.ManualControl.State.Automatic) {
            scope.launch { manualControl.close() }
        }
    }

    fun resume() {
        if (manualControl.state.value == com.shlok.ezer.core.run.ManualControl.State.Manual) {
            scope.launch { continueAfterScreenControl() }
            return
        }
        runControl.resume()
    }
    private fun takeoverAction(action: suspend (Takeover) -> Boolean) {
        val current = takeover ?: return
        scope.launch {
            manualControl.end {
                action(current).also { if (it) manualTarget = null }
            }
        }
    }

    fun takeOver(waitKey: Int?) = takeoverAction { it.handOver(waitKey) }
    fun handBack(waitKey: Int?) = takeoverAction { it.handBack(waitKey) }
    fun finishedMyself(waitKey: Int?) = takeoverAction { it.finishedMyself(waitKey) }
    fun skip(waitKey: Int?) = takeoverAction { it.skip(waitKey) }
    fun putAside(waitKey: Int?) = takeoverAction { it.putAside(waitKey) }

    
    fun togglePipSound() = phoneRuntime.togglePipSound()

    
    fun answer(text: String, tooLate: () -> Unit) = runControl.answer(text, tooLate)

    
    suspend fun answerFromChannel(text: String, askId: String): Boolean = runControl.answerFromChannel(text, askId)
    suspend fun confirmFromChannel(choice: ConfirmChoice, askId: String): Boolean = runControl.confirmFromChannel(choice, askId)

    
    fun cancelAsk(askId: String): Boolean = runControl.cancelAsk(askId)

    
    fun steer(text: String, messageId: String = UUID.randomUUID().toString()) = steerCoordinator.steer(text, messageId)

    
    fun steerRemote(text: String): String? = steerCoordinator.steerRemote(text)

    
    fun withdrawSteer(messageId: String): Boolean = steerCoordinator.withdrawSteer(messageId)

    
    fun handoffUnconsumed(cancelled: Boolean = stopPressed) = steerCoordinator.handoffUnconsumed(cancelled)

    
    @Volatile var usedGroups: List<String> = emptyList()
        private set

    fun joinedSteers(): List<String> = steerCoordinator.joinedSteers()

    
    fun joinedInterrupted(): List<String> = steerCoordinator.joinedInterrupted()

    
    fun joinedFinished(): List<String> = steerCoordinator.joinedFinished()

    
    internal val liveEvents = object : RunSink {
        override fun event(e: RunEvent) {
            when {
                e is RunEvent.Activity -> synchronized(service.taskState.shownLock) {
                    val n = synchronized(runState.activityLog) { runState.activityLog += e; runState.activityLog.size }
                    runState._activities.value = runState.logView(n)
                }
                e is RunEvent.State && e.name == RunEvent.State.REPLY_INTERRUPTED -> steerCoordinator.onInterrupted(e.detail)
                e is RunEvent.State && e.name == RunEvent.State.REPLY_FINISHED_BEFORE_STEER -> steerCoordinator.onFinished(e.detail)
                e is RunEvent.State && e.name == RunEvent.State.STEER_RECEIVED -> steerCoordinator.onSteerReceived(e.detail)
            }
        }
    }

    
    fun confirm(choice: ConfirmChoice, key: Int?) = runControl.confirm(choice, key)

    
    fun end(end: TaskState) = runControl.end(end)

    
    fun queue(position: Int) = runControl.queue(position)
    fun dequeue() = runControl.dequeue()

    
    internal val sandbox by lazy { AndroidSandbox(service, SandboxState.get(service), onShared = ::addShared, keeper = { g, n -> com.shlok.ezer.chat.KeptFiles.keep(service, conversationId, g, n) }) }

    internal val audioSettings by lazy { com.shlok.ezer.settings.VoiceSettings.get(service) }

    
    private suspend fun readWorkspaceAudio(path: String): ByteArray {
        val prefix = com.shlok.ezer.core.workspace.SandboxPaths.WORKSPACE + "/"
        val p = path.trim()
        val rel = if (p.startsWith(prefix)) p.removePrefix(prefix) else ""
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) {
            throw com.shlok.ezer.core.cap.transcribe.TranscribeError.Unsupported(
                "the path must be under ${com.shlok.ezer.core.workspace.SandboxPaths.WORKSPACE}",
            )
        }
        val dirs = SandboxDirs(service)
        val workspace = dirs.workspace(workspaceKey)
        return dirs.tree.shared {
            withContext(Dispatchers.IO) {
                dirs.gate.openRead(workspace, rel).use { g ->
                    if (g.size > 25L * 1024 * 1024) {
                        throw com.shlok.ezer.core.cap.transcribe.TranscribeError.TooLarge(g.size)
                    }
                    g.read(0, g.size.toInt())
                }
            }
        }
    }

    private val legacyTranscribePort by lazy {
        val voiceModels = com.shlok.ezer.voice.model.VoiceModelEnvironment.get(service)
        val choice = com.shlok.ezer.voice.SpeechSettings.get(service).choice.value as? com.shlok.ezer.voice.SpeechChoice.Provider
            ?: return@lazy null
        ProviderStore.get(service).provider(choice.providerId) ?: return@lazy null
        com.shlok.ezer.voice.AndroidTranscribePort(service, conversationId, choice, voiceModels.stt, ::readWorkspaceAudio)
    }

    
    internal val transcribePort: com.shlok.ezer.core.cap.transcribe.TranscribePort?
        get() {
            if (!OriginCapabilities.of(provenance).media) return null
            val voiceModels = com.shlok.ezer.voice.model.VoiceModelEnvironment.get(service)
            return taskTranscribePort(
                provenance,
                voiceModels.stt,
                legacyPort = { legacyTranscribePort },
                migratedPort = {
                    com.shlok.ezer.voice.AndroidTranscribePort(service, conversationId, null, voiceModels.stt, ::readWorkspaceAudio)
                },
            )
        }

    
    internal val imageSettings by lazy { com.shlok.ezer.settings.ImageModelSettings.get(service) }

    
    internal val imagePort by lazy {
        val state = imageSettings.state.value
        val choice = state.choice
        if (!state.active || choice == null || !OriginCapabilities.of(provenance).media) null
        else imageSettings.capabilities()?.let { caps ->
            com.shlok.ezer.settings.ProviderStore.get(service).imageModel(choice, caps, imageSettings)?.let { model ->
                com.shlok.ezer.media.AndroidImagePort(service, conversationId, model, caps, onGenerated = runState::addPhoto, onSaved = runState::addSaved)
            }
        }
    }

    
    internal suspend fun shareWorkspaceImage(path: String): com.shlok.ezer.media.ShareableFile? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val trimmed = path.trim()
        val prefix = com.shlok.ezer.core.workspace.SandboxPaths.WORKSPACE + "/"
        if (!trimmed.startsWith(prefix)) return@withContext null
        val rel = trimmed.removePrefix(prefix)
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return@withContext null
        val dirs = com.shlok.ezer.cap.sandbox.SandboxDirs(service)
        val bytes = dirs.tree.shared {
            dirs.gate.openRead(dirs.workspace(com.shlok.ezer.chat.WorkspaceResolver.resolveFor(service, conversationId)), rel).use { g ->
                if (g.size > 20L * 1024 * 1024) null else g.read(0, g.size.toInt())
            }
        } ?: return@withContext null
        val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        val mime = opts.outMimeType?.takeIf { it.startsWith("image/") } ?: return@withContext null
        com.shlok.ezer.media.ShareFileExporter(service).save(bytes, mime, trimmed.substringAfterLast('/'))
    }

    
    internal suspend fun shareWorkspaceVideo(path: String): com.shlok.ezer.media.ShareableFile? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val trimmed = path.trim()
        val prefix = com.shlok.ezer.core.workspace.SandboxPaths.WORKSPACE + "/"
        if (!trimmed.startsWith(prefix)) return@withContext null
        val rel = trimmed.removePrefix(prefix)
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return@withContext null
        val mime = android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(trimmed.substringAfterLast('.', "").lowercase())
            ?.takeIf { it.startsWith("video/") } ?: return@withContext null
        val dirs = com.shlok.ezer.cap.sandbox.SandboxDirs(service)
        dirs.tree.shared {
            dirs.gate.openRead(dirs.workspace(com.shlok.ezer.chat.WorkspaceResolver.resolveFor(service, conversationId)), rel).use { g ->
                if (g.size > com.shlok.ezer.media.AndroidVideoPort.MAX_BYTES) null
                else com.shlok.ezer.media.ShareFileExporter(service).save(g.input(), mime, trimmed.substringAfterLast('/'))
            }
        }
    }

    
    internal val videoPort by lazy {
        if (!OriginCapabilities.of(provenance).media) null
        else com.shlok.ezer.media.AndroidVideoPort(service, conversationId)
    }

    internal val videoSettings by lazy { com.shlok.ezer.settings.VideoSettings.get(service) }

    
    internal val videoGenerationPort by lazy {
        val state = videoSettings.state.value
        if (!state.active || !OriginCapabilities.of(provenance).media) null
        else com.shlok.ezer.settings.ProviderStore.get(service).videoModel(state.choice, videoSettings)?.let { model ->
            com.shlok.ezer.media.AndroidVideoGenerationPort(
                service, conversationId, model,
                com.shlok.ezer.settings.ProviderStore.modelHttp,
                onProgress = { stage -> statusNote(tr(videoStageText(stage))) },
                onGenerated = ::addVideo,
            )
        }
    }

    internal val audioPort by lazy {
        val state = audioSettings.state.value
        if (!state.enabled || !OriginCapabilities.of(provenance).media) null
        else {
            val voiceModels = com.shlok.ezer.voice.model.VoiceModelEnvironment.get(service)
            if (voiceModels.tts.migrated) migratedAudioPort(voiceModels, state) else legacyAudioPort(state)
        }
    }

    private fun legacyAudioPort(state: com.shlok.ezer.settings.VoiceSettingsState): com.shlok.ezer.media.AndroidAudioPort? {
        val choice = state.choice ?: return null
        return audioSettings.capabilities()?.let { caps ->
            com.shlok.ezer.settings.ProviderStore.get(service).ttsModel(choice, caps)?.let { model ->
                buildAudioPort(model, caps, choice.voice, choice.speed)
            }
        }
    }

    private fun migratedAudioPort(
        voiceModels: com.shlok.ezer.voice.model.VoiceModelEnvironment,
        state: com.shlok.ezer.settings.VoiceSettingsState,
    ): com.shlok.ezer.media.AndroidAudioPort? {
        val ref = voiceModels.tts.current() ?: return null
        return try {
            val protocol = voiceModels.tts.requireModel(ref).model.tts?.protocol
                ?.let { it.settingsProtocol() } ?: return null
            val caps = audioSettings.capabilities(protocol)
            val model = voiceModels.tts.createSpeaker(service, ref, caps)
            buildAudioPort(model, caps, state.voice, state.speed)
        } catch (_: com.shlok.ezer.voice.model.VoiceModelError) {
            null
        }
    }

    private fun buildAudioPort(
        model: com.shlok.ezer.core.model.TtsModel,
        caps: com.shlok.ezer.core.model.TtsCapabilities,
        defaultVoice: String,
        defaultSpeed: Float,
    ): com.shlok.ezer.media.AndroidAudioPort =
        com.shlok.ezer.media.AndroidAudioPort(
            service, conversationId, model, caps, onSaved = ::addSavedAudio,
            onGenerated = ::addAudio, defaultVoice = defaultVoice.ifBlank { null }, defaultSpeed = defaultSpeed,
            onSpeak = { response -> (service.application as com.shlok.ezer.EzerApp).voicePlayer.play(response.bytes, response.mime) },
            resolveWorkspace = { workspaceKey },
        )

    
    fun addShared(f: SharedFile) = runState.addShared(f)

    
    fun addAudio(a: com.shlok.ezer.core.agent.GeneratedAudio) = runState.addAudio(a)

    
    fun addSavedAudio(s: com.shlok.ezer.core.model.SavedAudio) = runState.addSavedAudio(s)

    fun addVideo(v: com.shlok.ezer.core.agent.GeneratedVideo) = runState.addVideo(v)
    fun addMiniApp(m: com.shlok.ezer.core.miniapp.MiniAppMark) = runState.addMiniApp(m)

    fun addSaved(s: com.shlok.ezer.core.cap.image.SavedImage) = runState.addSaved(s)

    fun clearTakeoverStage() = runState.clearTakeoverStage()

    
    fun shownState(): TaskState? = runState.shownState()

    
    private fun withRetestHint(end: TaskState): TaskState {
        if (end !is TaskState.Failed || env.modelFactory !== TaskEnvironment.defaultModelFactory) return end
        return RetestHint.apply(end, modelSnapshot?.retestProvider) { tr(R.string.fail_model_untested, it) }
    }

    
    private suspend fun cleanup(c: RunAssembly) {
        withContext(NonCancellable) { manualControl.close() }
        manualTarget = null
        manualTargetNow = null
        activePhoneDisplay = null
        if (resultReadyAtMs == 0L) resultReadyAtMs = SystemClock.elapsedRealtime()
        handoffUnconsumed()
        c.side.cancel()
        runState._frames.value = null
        runState._phoneFrames.value = null
        runState._webOpen.value = false
        synchronized(runState.publishLock) { runState.ended = true }
        if (awake != null && service.hasQueuedRuns()) wakeHandoff = service.wakeLock.lease().also { it.acquire() }
        awake?.close()
        awake = null
        c.shellDeath?.let { d -> runCatching { c.shellBinder?.unlinkToDeath(d, 0) } }
        loop = null
        children = null
        mcpConnections?.close()
        mcpConnections = null
        c.mcpEvents?.close()
        c.liveFeed?.close()
        gate = null
        takeover = null
        handoverRef = null
        sideScope = null
        withContext(Dispatchers.Main + NonCancellable) { runCatching { UserBrowser.existing()?.loans?.end(key) } }
        withContext(Dispatchers.IO + NonCancellable) {
            try {
                val apps = phone?.takeIf { !shellDied }?.let { p ->
                    p.display.current?.let { d -> AppsAfterTaskEnd.finish(p.shell, d.displayId, c.afterTask) }
                }
                c.record?.let { r ->
                    apps?.let { r.event(RunEvent.State(System.currentTimeMillis(), "apps_after_task", it.detail)) }
                    val cost = c.tally.cost?.let { usage ->
                        val tables = usage.tariffsWithUsage().associateWith { id ->
                            withTimeoutOrNull(2_000L) { priceBook.table(id) }.also {
                                if (it == null && BuildConfig.DEBUG) Log.d(TAG, "$id price table unavailable")
                            }
                        }
                        usage.estimate(tables)
                    }
                    r.event(c.tally.event(System.currentTimeMillis(), cost))
                    r.close()
                    if (BuildConfig.DEBUG) c.runRecords?.mirrorToExternal(r.runId)
                }
                try { c.mute?.restoreAll() } finally { recovery.endRun(key) }
                if (c.connection != null) runCatching { recovery.releaseAnimations(phone?.shell?.takeIf { !shellDied }) }
                c.watcher?.close()
            } finally {
                c.resources.close()
            }
        }
        phone = null
        runState._displayId.value = -1
        service.center.seats.release(key)
        runState._pipInput.value = null
        runState._pipSoundOn.value = false
        runState._appShown.value = false
        if (c.connection != null) phoneServices.sharedShell.release()
        withContext(Dispatchers.Main + NonCancellable) { service.finishTaskRelock(this@TaskRun) }
    }

    suspend fun execute(priorTurns: List<Turn>): TaskState {
        noticeTainted = NoticeTurn.tainted(priorTurns)
        guest = channelPeer?.let { peer ->
            peer.group != null && com.shlok.ezer.channel.RemoteChannels.of(service.application).runtimeFor(peer.channelId)?.allowsPhoneTasks(peer) != true
        } ?: false
        phone = null
        val a = RunAssembly(
            traces = com.shlok.ezer.record.DetailedTraces.of(service.application),
            side = CoroutineScope(
                scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]) +
                    CoroutineExceptionHandler { _, e -> EzerLog.w(TAG, "task side job failed", e) },
            ),
        )
        sideScope = a.side
        try {
            awake = KeepAwake(service.wakeLock.lease(), a.side).also { it.onState(runState._state.value) }
            wakeHandoff?.release()
            wakeHandoff = null
            val (choice, effort) = withContext(Dispatchers.IO) {
                runCatching {
                    val conversations = ConversationStore.shared(service)
                    conversations.runMainChoice(conversationId) to conversations.runReasoningEffort(conversationId)
                }.getOrDefault(null to null)
            }
            val snapshot = env.modelSnapshot(service, session, choice, effort).also { modelSnapshot = it }
            val m = assembleModels(snapshot) ?: return TaskState.Failed(tr(R.string.fail_no_main_model), FailKind.Environment)
            val ph = assemblePhone(a)
            val taskGate = assembleGate(ph)
            val rec = assembleRecord(a)
            val mem = assembleMemory(m, ph)
            val web = assembleWeb(a, ph)
            if (conditionCheck && web == null) return TaskState.Failed(tr(R.string.fail_no_web), FailKind.Environment)
            lendPage(a, m, ph, web)
            val pr = assemblePrompt(a, priorTurns)
            val t = assembleTools(a, m, ph, mem, rec, pr, web)
            val agent = assembleAgent(a, m, ph, taskGate, mem, rec, pr, web, t, priorTurns)
            assembleTakeover(a, agent, ph, t)
            val end = withContext(a.tally) { agent.run(pr.runSpec, inbox) }
            resultReadyAtMs = SystemClock.elapsedRealtime()
            return end.also { manualControl.awaitAutomatic(); usedGroups = agent.usedGroups.toList() }.let(::localizeTaskFailure).let(::withRetestHint)
        } finally {
            cleanup(a)
        }
    }

    @Volatile internal var handoverRef: Takeover? = null
    @Volatile private var sideScope: CoroutineScope? = null

    
    @Volatile internal var kit: LearnKit? = null

    
    fun draftText(): String? = runState.draftText()

    
    fun hasStopMaterial(draft: String?): Boolean = runState.hasStopMaterial(draft)

    
    suspend fun checkpointSummary(): String? = runTeardown.checkpointSummary()

    
    suspend fun stopSummary(draft: String?): String? = runTeardown.stopSummary(draft)

    
    suspend fun settleOutcome(end: TaskState, conversations: ConversationStore): JudgedOutcome? = runTeardown.settleOutcome(end, conversations)

    
    
    @Volatile internal var noticeTainted = false

    suspend fun learnAfter(end: TaskState, outcome: RunOutcome?, conversations: ConversationStore) = runTeardown.learnAfter(end, outcome, conversations)

    private fun videoStageText(stage: com.shlok.ezer.core.model.VideoJobStage): Int = when (stage) {
        com.shlok.ezer.core.model.VideoJobStage.Submitted -> R.string.task_video_submitted
        com.shlok.ezer.core.model.VideoJobStage.Queued -> R.string.task_video_queued
        com.shlok.ezer.core.model.VideoJobStage.Running -> R.string.task_video_running
    }

    
    private fun statusNote(text: String) {
        val s = state.value as? TaskState.Running ?: return
        publish(s.copy(note = text))
    }

    internal fun publish(state: TaskState) {
        if (!TaskService.loopMayPublish(state)) return
        val shown = when {
            state is TaskState.Running && manualControl.state.value in setOf(com.shlok.ezer.core.run.ManualControl.State.Requesting, com.shlok.ezer.core.run.ManualControl.State.Manual) ->
                TaskState.Held(TaskGate.paused(tr(R.string.gate_user_on_page)))
            state is TaskState.Running && gate?.movedAwayPending == true -> TaskState.Held(TaskGate.paused(TaskGate.MOVED_AWAY))
            state is TaskState.Running && gate?.userOnPagePending == true -> TaskState.Held(TaskGate.paused(TaskGate.USER_ON_PAGE))
            else -> state
        }
        synchronized(runState.publishLock) {
            if (runState.ended) return
            runState.setState(shown)
            awake?.onState(state)
        }
        service.refreshNotifications(this)
    }

    
    internal fun takeoverMessage(state: TaskState): String? = runControl.takeoverMessage(state)

    internal companion object {
        
        const val WEB_FRAME_MS = 500L
        const val SHELL_WAIT_MS = 15_000L
        const val DISPLAY_RETRY_MS = 1_000L
        val WAITING_DISPLAY: String get() = tr(R.string.task_waiting_display)
        const val A11Y_WAIT_MS = 5_000L
        val NO_PHONE_HELPER: String get() = tr(R.string.task_no_phone_helper)
        val NO_PHONE_HELPER_USB: String get() = tr(R.string.task_no_phone_helper_usb)
        val NO_PHONE_HELPER_SHIZUKU: String get() = tr(R.string.task_no_phone_helper_shizuku)
        const val TAG = "EzerTask"
    }
}
