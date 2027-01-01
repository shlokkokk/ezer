package com.shlok.ezer.voicecall.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.shlok.ezer.contracts.VoiceDeskAccess
import com.shlok.ezer.core.agent.Turn as ChatTurn
import com.shlok.ezer.core.engine.assembly.DeskToolIndex
import com.shlok.ezer.core.engine.frontdesk.DeskPersona
import com.shlok.ezer.core.engine.frontdesk.DeskPrompt
import com.shlok.ezer.core.engine.frontdesk.DeskTaskPhase
import com.shlok.ezer.core.engine.frontdesk.DeskToolSet
import com.shlok.ezer.core.engine.frontdesk.DeskTools
import com.shlok.ezer.core.engine.frontdesk.LlmBrain
import com.shlok.ezer.core.engine.frontdesk.opening
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.voice
import com.shlok.ezer.ui.components.appDetailsIntent
import com.shlok.ezer.voice.CallRealtimeSession
import com.shlok.ezer.voice.CallVoiceProfile
import com.shlok.ezer.voice.CallVoiceProtocol
import com.shlok.ezer.voice.model.VoiceModelRef
import com.shlok.ezer.voice.LiveVoiceOpener
import com.shlok.ezer.voice.LiveVoiceConfig
import com.shlok.ezer.voice.LiveVoiceCredentials
import com.shlok.ezer.voice.LiveVoiceException
import com.shlok.ezer.voice.cascade.CallUse
import com.shlok.ezer.voice.cascade.CascadeEngine
import com.shlok.ezer.voice.model.CallEngine
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.model.VoiceModelError
import com.shlok.ezer.voice.ui.MicDenial
import com.shlok.ezer.voicecall.AndroidVoiceCallAudio
import com.shlok.ezer.voicecall.ECHO_WINDOW_CAPACITY_CHARS
import com.shlok.ezer.voicecall.EndReason
import com.shlok.ezer.voicecall.RingBuffer
import com.shlok.ezer.voicecall.VOICECALL_IDLE_CUE
import com.shlok.ezer.voicecall.VoiceCallAudioRoute
import com.shlok.ezer.voicecall.VoiceCallConversation
import com.shlok.ezer.voicecall.VoiceCallFeed
import com.shlok.ezer.voicecall.VoiceCallLine
import com.shlok.ezer.voicecall.VoiceCallModel
import com.shlok.ezer.voicecall.VoiceCallRequest
import com.shlok.ezer.voicecall.VoiceCallSession
import com.shlok.ezer.voicecall.VoiceCallState
import com.shlok.ezer.voicecall.VoiceCallTaskLink
import com.shlok.ezer.voicecall.VoiceCallTranscript
import com.shlok.ezer.voicecall.VoiceDeskBridge
import com.shlok.ezer.voicecall.deskReportSpeech
import com.shlok.ezer.voicecall.typedDeskResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

@Stable
class VoiceCallHolder(
    val session: VoiceCallSession,
    val busy: StateFlow<Boolean>,
    val audioRoute: VoiceCallAudioRoute,
    val transcript: VoiceCallTranscript,
    val feed: VoiceCallFeed,
    val screens: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    val frames: (String) -> StateFlow<Bitmap?>? = { null },
    
    val conversationId: String = "",
) {
    
    val callId: String get() = transcript.callId

    
    var watching by mutableStateOf<String?>(null)
}

sealed interface VoiceCallStage {
    data class Gate(val stage: VoiceCallGateStage) : VoiceCallStage
    data class InCall(val call: VoiceCallHolder) : VoiceCallStage
}

@Stable
class VoiceCallController(
    internal val deps: VoiceCallDeps,
    private val micGranted: () -> Boolean,
    private val micPermanentlyDenied: () -> Boolean,
    private val markMicDenied: () -> Unit,
) {
    var stage by mutableStateOf<VoiceCallStage?>(null)
        private set

    
    var showPage: () -> Unit = {}
    
    var hidePage: () -> Unit = {}

    
    val live: VoiceCallHolder?
        get() = (stage as? VoiceCallStage.InCall)?.call?.takeIf { it.session.state.value !is VoiceCallState.Ended }

    @Volatile private var currentRealtime: CallRealtimeSession? = null
    private var callScope: CoroutineScope? = null

    /** After migration both entry points resolve the active model through this one controller. */
    private val realtime = VoiceModelEnvironment.get(deps.context).realtime
    private val cascade = CascadeEngine(deps.context)

    /** Standard calls (listen → think → speak) need no realtime model; their gate is the cascade's readiness. */
    private fun standard(): Boolean = realtime.migrated && cascade.engine(CallUse.InApp) == CallEngine.Standard

    /** The active realtime profile; legacy reads the profile store, migrated reads the catalog. */
    private fun activeProfile(): CallVoiceProfile? {
        if (!realtime.migrated) return deps.profile()
        val ref = realtime.current() ?: return null
        return runCatching { realtime.profile(ref) }.getOrNull()
    }

    private fun activeCredentials(profile: CallVoiceProfile): LiveVoiceCredentials? =
        if (realtime.migrated) runCatching { realtime.credentials() }.getOrNull()
        else deps.credentials(profile.id)

    
    private fun cancelCallScope() {
        callScope?.cancel()
        callScope = null
        currentRealtime = null
    }

    
    fun start() {
        val current = stage
        if (current is VoiceCallStage.InCall) {
            if (current.call.session.state.value !is VoiceCallState.Ended) {
                showPage()
                return
            }
            runCatching { current.call.audioRoute.end() }
        }
        if (standard()) {
            if (cascade.blocker(CallUse.InApp) != null) {
                stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedListenSpeak)
                return
            }
            when {
                micGranted() -> openCall()
                micPermanentlyDenied() -> stage = VoiceCallStage.Gate(VoiceCallGateStage.PermissionDenied)
                else -> stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedPermission)
            }
            return
        }
        val profile = activeProfile()
        if (profile == null) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedCredentials)
            return
        }
        if (!profile.protocol.supportsInAppCall) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.UnsupportedProtocol)
            return
        }
        if (!profile.credentialsConfigured || activeCredentials(profile) == null) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedCredentials)
            return
        }
        when {
            micGranted() -> openCall()
            micPermanentlyDenied() -> stage = VoiceCallStage.Gate(VoiceCallGateStage.PermissionDenied)
            else -> stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedPermission)
        }
    }

    
    fun onPermissionResult(granted: Boolean) {
        if (granted) {
            openCall()
        } else {
            markMicDenied()
            stage = VoiceCallStage.Gate(
                if (micPermanentlyDenied()) VoiceCallGateStage.PermissionDenied else VoiceCallGateStage.NeedPermission,
            )
        }
    }

    
    fun onResume() {
        val current = stage
        if (current is VoiceCallStage.Gate && (current.stage == VoiceCallGateStage.NeedPermission || current.stage == VoiceCallGateStage.PermissionDenied) && micGranted()) openCall()
    }

    
    fun collapse() {
        when (val current = stage) {
            is VoiceCallStage.Gate -> stage = null
            is VoiceCallStage.InCall -> {
                hidePage()
                when (current.call.session.state.value) {
                    is VoiceCallState.Ended -> {
                        runCatching { current.call.audioRoute.end() }
                        stage = null
                        cancelCallScope()
                    }
                    is VoiceCallState.Failed -> {
                        current.call.session.end(EndReason.Hangup)
                        runCatching { current.call.audioRoute.end() }
                        stage = null
                        cancelCallScope()
                    }
                    else -> Unit
                }
            }
            null -> Unit
        }
    }

    
    fun openTask(taskId: String, phase: DeskTaskPhase) {
        val run = VoiceCallTaskLink.runFor(phase, deps.liveRun(taskId)) { deps.turns(taskId) }
        if (run == null) deps.openConversation(taskId) else deps.openRun(run)
    }

    
    fun teardown() {
        val current = stage as? VoiceCallStage.InCall ?: return
        runCatching {
            if (current.call.session.state.value !is VoiceCallState.Ended) current.call.session.end(EndReason.Hangup)
        }
        runCatching { current.call.audioRoute.end() }
        stage = null
        cancelCallScope()
        val session = current.call.session
        val transcript = current.call.transcript
        deps.appScope.launch {
            session.awaitFinished()
            transcript.close()
        }
    }

    private fun openCall() {
        (stage as? VoiceCallStage.InCall)?.let { runCatching { it.call.audioRoute.end() } }
        cancelCallScope()
        val standard = standard()
        val profile = if (standard) null else activeProfile()
        if (!standard && (profile == null || !profile.protocol.supportsInAppCall)) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.UnsupportedProtocol)
            return
        }
        val conversation = VoiceCallConversation.pick(deps.conversationId(), deps.deskParent, deps.newConversation)
        val transcript = VoiceCallTranscript(
            conversationId = { conversation },
            appendTurn = deps.appendTurn,
            writeScope = deps.appScope,
            recordCall = deps.recordCall,
        )
        val desk = deps.desks.desk(conversation)
        val feed = VoiceCallFeed()
        val echoWindow = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(echoWindow)
        val executor = deps.desks.executor(conversation, gate)
        val bridge = VoiceDeskBridge(desk, executor, { currentRealtime }, ::deskReportSpeech, onSpoken = echoWindow::append)
        val line = VoiceCallLine(if (standard) listOf(stepByStep(conversation)) else liveModels(profile!!, conversation))
        lateinit var session: VoiceCallSession
        val idleMinutes = VoiceModelEnvironment.get(deps.context).catalog.state.value.selections.idleMinutes
        val callScope = CoroutineScope(SupervisorJob(deps.scope.coroutineContext[kotlinx.coroutines.Job]) + Dispatchers.Default)
        this.callScope = callScope
        session = VoiceCallSession(
            scope = callScope,
            audio = AndroidVoiceCallAudio(deps.context),
            foregroundResumed = deps.foregroundResumed,
            connect = { line.open().also { currentRealtime = it } },
            line = line,
            greeting = S.voice.voicecallGreeting,
            echoWindow = echoWindow,
            idleMs = idleMinutes.takeIf { it > 0 }?.let { it * 60_000L },
            idleCue = VOICECALL_IDLE_CUE,
            idleLine = S.voice.voicecallIdleLine,
            requestGate = gate,
            onDeskCall = { callId, name, args ->
                callScope.launch {
                    val result = bridge.onFunctionCall(callId, name, args)
                    startedTask(result)?.let(transcript::onTask)
                }
            },
            onTypedText = { text ->
                callScope.launch {
                    val result = bridge.dispatchTyped(text)
                    startedTask(result)?.let(transcript::onTask)
                    typedDeskResult(result).let {
                        transcript.onAssistant(it)
                        feed.onAssistant(it)
                    }
                    session.onLocalReply()
                }
            },
            onUserTranscript = { text, isFinal ->
                feed.onUser(text, isFinal)
                if (isFinal) transcript.onUser(text)
            },
            onAssistantTranscript = { text, isFinal ->
                feed.onAssistant(text)
                if (isFinal) transcript.onAssistant(text)
            },
            onAssistantDraft = feed::onAssistantDraft,
        )
        val attached = runCatching { deps.attachService(session) }.getOrElse {
            session.end(EndReason.Hangup)
            return
        }
        if (!attached) {
            session.end(EndReason.Hangup)
            return
        }
        callScope.launch(start = CoroutineStart.UNDISPATCHED) {
            bridge.attachWhileLive(session.state)
            if (this@VoiceCallController.callScope === callScope) currentRealtime = null
        }
        callScope.launch {
            desk.active.collect {
                feed.onTasks(it)
                session.onActivity()
            }
        }
        val busy = desk.active
            .map { views -> views.any { it.state == DeskTaskPhase.Running || it.state == DeskTaskPhase.Queued } }
            .stateIn(callScope, SharingStarted.Eagerly, false)
        stage = VoiceCallStage.InCall(
            VoiceCallHolder(session, busy, VoiceCallAudioRoute(deps.context), transcript, feed, deps.screens, deps.frames, conversation),
        )
        showPage()
    }

    
    /** The chosen live model, its backups that have a key, and the step-by-step call when the user added it as the last way out. */
    private fun liveModels(chosen: CallVoiceProfile, conversation: String): List<VoiceCallModel> {
        val current = realtime.current().takeIf { realtime.migrated }
            ?: return listOf(VoiceCallModel(chosen.name.ifBlank { chosen.model }) {
                connectLive(conversation, chosen, activeCredentials(chosen) ?: throw LiveVoiceException(LiveVoiceException.Kind.AUTH))
            })
        val selections = realtime.catalog.state.value.selections
        val backups = selections.realtimeFallbacks.mapNotNull { ref ->
            val profile = runCatching { realtime.profile(ref) }.getOrNull()
                ?.takeIf { it.protocol.supportsInAppCall && it.credentialsConfigured } ?: return@mapNotNull null
            liveModel(ref, profile, conversation)
        }
        val last = if (selections.realtimeThenStandard && cascade.blocker(CallUse.InApp) == null) stepByStep(conversation) else null
        return listOf(liveModel(current, chosen, conversation)) + backups + listOfNotNull(last)
    }

    private fun liveModel(ref: VoiceModelRef, shown: CallVoiceProfile, conversation: String) =
        VoiceCallModel(shown.name.ifBlank { shown.model }, hasFreeKey = { realtime.hasFreeKey(ref) }) {
            try {
                realtime.open(ref) { profile, credentials -> connectLive(conversation, profile, credentials) }
            } catch (e: VoiceModelError) {
                throw LiveVoiceException(LiveVoiceException.Kind.AUTH)
            }
        }

    private suspend fun connectLive(conversation: String, p: CallVoiceProfile, credentials: LiveVoiceCredentials): CallRealtimeSession {
        val board = deps.desks.background(conversation).opening(deps.turns(conversation)).orEmpty().take(MAX_OPENING_BOARD_CHARS)
        return LiveVoiceOpener.open(
            p.protocol,
            p.endpoint,
            credentials,
            LiveVoiceConfig(
                systemPrompt = board,
                speaker = p.speaker,
                model = p.model,
                agentTools = true,
                deskPersona = deps.persona(),
            ),
        )
    }

    /** Listen, think and speak with three models, each with backups of its own. */
    private fun stepByStep(conversation: String) = VoiceCallModel(S.voice.voicecallStepByStep) {
        try {
            cascade.open(
                CallUse.InApp,
                DeskPrompt.user(spoken = true, persona = deps.persona(), toolIndex = DeskToolIndex.text),
                DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec),
                language = null,
                prior = deps.turns(conversation),
                background = deps.desks.background(conversation),
                meter = deps.meter(conversation),
            )
        } catch (e: VoiceModelError) {
            throw LiveVoiceException(LiveVoiceException.Kind.AUTH)
        }
    }

    private fun startedTask(result: kotlinx.serialization.json.JsonObject): String? {
        val status = (result["status"] as? JsonPrimitive)?.content
        if (status != "started" && status != "queued") return null
        return (result["task_id"] as? JsonPrimitive)?.content
    }

    private companion object {
        
        const val MAX_OPENING_BOARD_CHARS = 4_000
    }
}

class VoiceCallDeps(
    val context: android.content.Context,
    val scope: CoroutineScope,
    
    val appScope: CoroutineScope,
    val profile: () -> CallVoiceProfile,
    val credentials: (String) -> LiveVoiceCredentials?,
    val foregroundResumed: StateFlow<Boolean>,
    
    val desks: VoiceDeskAccess,
    val conversationId: () -> String?,
    
    val newConversation: () -> String,
    
    val deskParent: (String) -> String? = { null },
    
    val turns: (String) -> List<ChatTurn>,
    val appendTurn: suspend (String, ChatTurn) -> Unit,
    
    val recordCall: suspend (String, com.shlok.ezer.chat.ConversationCall) -> Unit = { _, _ -> },
    val attachService: (VoiceCallSession) -> Boolean,
    
    val persona: () -> DeskPersona = { DeskPersona() },
    
    val openConversation: (String) -> Unit = {},
    
    val openRun: (runId: String) -> Unit = {},
    
    val calls: (String) -> kotlinx.coroutines.flow.Flow<List<com.shlok.ezer.chat.ConversationCall>> = { kotlinx.coroutines.flow.flowOf(emptyList()) },
    
    val openCallRecord: (conversationId: String, callId: String) -> Unit = { _, _ -> },
    
    val liveRun: (String) -> String? = { null },
    
    val screens: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    
    val frames: (String) -> StateFlow<Bitmap?>? = { null },
    
    val meter: (String) -> com.shlok.ezer.core.engine.model.ConversationMeter? = { null },
)

@Composable
fun rememberVoiceCallController(deps: VoiceCallDeps): VoiceCallController {
    val context = LocalContext.current
    return remember(deps) {
        VoiceCallController(
            deps,
            micGranted = {
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            },
            micPermanentlyDenied = {
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED &&
                    MicDenial.Call.blocked(context)
            },
            markMicDenied = { MicDenial.Call.record(context, denied = true) },
        )
    }
}

@Composable
fun VoiceCallHost(
    controller: VoiceCallController,
    openSignal: Int,
    onGoConfigure: (VoiceCallGateStage) -> Unit,
    showPage: () -> Unit,
    hidePage: () -> Unit,
) {
    val context = LocalContext.current
    SideEffect {
        controller.showPage = showPage
        controller.hidePage = hidePage
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        controller.onPermissionResult(granted)
    }
    LaunchedEffect(openSignal) { if (openSignal > 0) controller.start() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { controller.onResume() }
    DisposableEffect(controller) { onDispose { controller.teardown() } }

    val call = (controller.stage as? VoiceCallStage.InCall)?.call
    LaunchedEffect(call) {
        if (call == null) return@LaunchedEffect
        call.session.state.collect { state ->
            when (state) {
                is VoiceCallState.Active -> {
                    call.audioRoute.begin()
                    call.transcript.onConnected(state.startedAt)
                }
                is VoiceCallState.Failed -> call.audioRoute.end()
                is VoiceCallState.Ended -> {
                    call.audioRoute.end()
                    call.transcript.close(state.reason.wire)
                }
                else -> Unit
            }
        }
    }

    val gate = controller.stage as? VoiceCallStage.Gate ?: return
    VoiceCallGate(
        gate.stage,
        onRequestPermission = { permission.launch(Manifest.permission.RECORD_AUDIO) },
        onOpenSettings = {
            context.startActivity(appDetailsIntent(context))
        },
        onGoConfigure = {
            controller.collapse()
            onGoConfigure(gate.stage)
        },
        onCollapse = controller::collapse,
    )
}

@Composable
fun VoiceCallScreen(controller: VoiceCallController, onGone: () -> Unit) {
    val call = (controller.stage as? VoiceCallStage.InCall)?.call
    if (call == null) {
        LaunchedEffect(Unit) { onGone() }
        return
    }
    BackHandler { controller.collapse() }
    val deps = controller.deps
    val calls by remember(call) { deps.calls(call.conversationId) }.collectAsState(emptyList())
    VoiceCallPage(
        call,
        onCollapse = controller::collapse,
        onOpenTask = { controller.openTask(it.taskId, it.phase) },
        calls = calls,
        onOpenRecord = { deps.openCallRecord(call.conversationId, it) },
    )
}
