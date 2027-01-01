package com.shlok.ezer.task

import android.content.Context
import android.os.Build
import android.util.Log
import android.view.Display
import com.shlok.ezer.cap.web.LazyWebPort
import com.shlok.ezer.cap.web.WebHandover
import com.shlok.ezer.cap.web.WebSites
import com.shlok.ezer.contracts.ChannelTaskAccess
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.model.ModelRouter
import com.shlok.ezer.core.engine.agent.model.RetryingChatModel
import com.shlok.ezer.core.engine.knowledge.ChannelFacts
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.web.WEB
import com.shlok.ezer.core.engine.replay.RouteMatcher
import com.shlok.ezer.core.run.RunInput
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.tool.HandBack
import com.shlok.ezer.core.tool.HandoverActivity
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.platform.AppLabels
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.takeover.HandoverActivityCounter
import com.shlok.ezer.takeover.Takeover
import com.shlok.ezer.takeover.TakeoverPort
import com.shlok.ezer.takeover.stoppedAt
import com.shlok.ezer.task.TaskRun.Companion.TAG
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun TaskRun.stepGate(ph: RunPhone, taskGate: TaskGate, surface: () -> String?): suspend ((com.shlok.ezer.core.agent.TaskState?) -> Unit) -> Unit = { w ->
    phone?.screen?.agentActAt = android.os.SystemClock.uptimeMillis()
    if (ph.phoneScreen.acquired && surface() != WEB) phone?.screen?.let { phoneRuntime.awaitUserPick(it, taskGate, w) }
    if (taskGate.pass({ ph.phoneScreen.acquired && surface() != WEB }, w))
        throw com.shlok.ezer.core.safety.gate.ScreenRecoveryRequired()
}

internal suspend fun TaskRun.assembleAgent(a: RunAssembly, m: RunModels, ph: RunPhone, taskGate: TaskGate, mem: RunMemory, rec: RunRecord, pr: RunPrompt, web: LazyWebPort?, t: RunTools, priorTurns: List<Turn>): AgentLoop {
    var runRecords by a::runRecords
    var dispatcher by a::dispatcher
    var mcpEvents by a::mcpEvents
    var liveFeed by a::liveFeed
    val model = m.model
    val light = m.light
    val decision = m.decision
    val routedLight = m.routedLight
    val lightFallbacks = m.lightFallbacks
    val knowledge = m.knowledge
    val phoneScreen = ph.phoneScreen
    val apps = mem.apps
    val speed = mem.speed
    val switches = mem.switches
    val memory = mem.memory
    val profileSnapshot = mem.profileSnapshot
    val utterances = mem.utterances
    val catalog = mem.catalog
    val sink = rec.sink
    val trace = rec.trace
    val userScreens = pr.userScreens
    val basePrompt = pr.basePrompt
    val personaLabel = pr.personaLabel
    val runSpec = pr.runSpec
    val promptTransform = t.promptTransform
    val tools = t.tools

    val miniApps = (service.applicationContext as? com.shlok.ezer.contracts.MiniAppsAccess.Owner)?.miniAppsAccess
    val miniAppIndex = if (miniApps?.indexWanted(provenance.origin, runSpec.miniappScope, conditionCheck) == true) {
        withContext(Dispatchers.IO) {
            runCatching { miniApps.index(goal, conversationId, runSpec.miniappScope) }
                .onFailure { EzerLog.w(TAG, "could not build the mini app index", it) }.getOrNull()
        }
    } else null

    val chainModels = m.mainFallbacks
    val agent = AgentLoop(
        model, tools,
        basePrompt,
        promptTransform = promptTransform,
        gate = stepGate(ph, taskGate) { dispatcher?.surface }, knowledge = knowledge, screenMaps = memoryRuntime.screenMaps(), sink = sink, trace = trace, installedApps = { apps },
        appKinds = com.shlok.ezer.cap.phone.SystemAppKinds(service),
        channelFacts = if (guest) null else suspend {
            val registry = WebSites.registry(service)
            ChannelFacts(
                installed = apps.map { it.first }.toSet(),
                loggedInSites = withContext(Dispatchers.IO) { registry.list().filter { it.loggedInByUser }.map { it.host }.toSet() },
                webAvailable = web != null,
                challengedSites = withContext(Dispatchers.IO) { registry.challengedSites() },
            )
        },
        maxSteps = env.evalHooks.maxSteps ?: runSpec.stepBudget ?: AgentLoop.UNLIMITED_STEPS,
        reviewFinalAnswer = false,
        inputTimeoutMs = TaskService.INPUT_TIMEOUT_MS,
        confirmations = ConfirmationGate(com.shlok.ezer.core.safety.gate.TaskTrust(com.shlok.ezer.settings.trust(service), conversationId)),
        approvals = a.approvals(this),
        deskNote = brief ?: com.shlok.ezer.core.general.peopleNote(runSpec.people),
        deskWords = withContext(Dispatchers.IO) {
            val store = com.shlok.ezer.contracts.ConversationOps.of(service)
            store.deskParent(conversationId)?.let { parent ->
                store.turns(parent).filterNot(com.shlok.ezer.core.engine.agent.talk.NoticeTurn::isNotice).map { it.userText }
            }.orEmpty()
        },
        miniapps = miniAppIndex,
        confirmTimeoutMs = TaskService.CONFIRM_TIMEOUT_MS,
        selfPackage = service.packageName,
        flags = speed,
        modelFallbacks = chainModels,
        router = routedLight?.let { ModelRouter(model, it, fallbacks = lightFallbacks) },
        stagePlanner = light,
        routes = if (speed.replay) RouteMatcher(light ?: model, routeStore, knowledge, decision) { detail ->
            sink.event(RunEvent.State(System.currentTimeMillis(), "jev_route", detail))
        } else null,
        skills = catalog,
        memory = memory,
        interaction = service.interaction(conversationId, askPeer().also { askThread = it?.threadId }, key),
        profileSnapshot = profileSnapshot,
        streamReplies = true,
        stages = chipStages.takeIf { Build.VERSION.SDK_INT >= 36 && provenance.origin == RunOrigin.Ui },
        userScreens = userScreens,
        outwardPacing = ph.pace.outwardPacing(),
        personaLabel = personaLabel,
        copyName = { pkg ->
            phone?.screen?.target?.value?.takeIf { it.packageName == pkg }?.let { phoneRuntime.copyUser(it.userId) }
                ?.let { user -> AppLabels.label(service, pkg, user) }
        },
    )
    loop = agent
    liveFeed = agent.events.subscribe(liveEvents)
    mcpExternalId?.let { mcpEvents = RemoteTaskHub.of(service.application).attach(it, agent.events) }
    kit = LearnKit(switches, memory, utterances, tools, agent, catalog, knowledge,
        RetryingChatModel(listOf(model) + m.mainFallbacks), light?.let { RetryingChatModel(listOf(it) + lightFallbacks) },
        runRecords, agent.flags.replay, priorTurns)
    return agent
}

internal suspend fun TaskRun.assembleTakeover(a: RunAssembly, agent: AgentLoop, ph: RunPhone, t: RunTools) {
    var webStack by a::webStack
    val side = a.side
    val tools = t.tools
    suspend fun <T> io(fallback: T, call: () -> T): T =
        withContext(Dispatchers.IO) { runCatching(call).getOrDefault(fallback) }
    var counter: HandoverActivityCounter? = null
    var counting: Job? = null
    val handover = Takeover(object : TakeoverPort {
        override suspend fun agentTopTask() = phone?.let { p -> p.display.current?.let { d -> io(-1) { p.shell.topTaskId(d.displayId) } } } ?: -1
        override suspend fun targetTask() = phone?.screen?.target?.value?.taskId ?: -1
        override fun targetPackage() = phone?.screen?.target?.value?.packageName
        override suspend fun packageOf(taskId: Int) = phone?.let { p -> io(null) { p.shell.packageOfTask(taskId) } }
        override suspend fun displayOf(taskId: Int) = phone?.let { p -> io(-1) { p.shell.displayOfTask(taskId) } } ?: -1
        override suspend fun moveToMain(taskId: Int) = moveTask(taskId, Display.DEFAULT_DISPLAY)
        override suspend fun moveBack(taskId: Int) = moveBackToAgent(taskId)
        override suspend fun restoreTarget() = moveBackTarget(ph, fromMainOnly = true)
        override fun setSound(packageName: String, on: Boolean) {
            val p = phone ?: return
            val user = p.screen.target.value?.takeIf { it.packageName == packageName }?.let { phoneRuntime.copyUser(it.userId) }
            if (on) {
                if (!p.audio.release(packageName, user)) EzerLog.w(TAG, "could not restore sound of $packageName for takeover")
            } else {
                p.audio.opened(packageName, user)
            }
        }
        override fun unmute(packageName: String) {
            val p = phone ?: return
            val user = p.screen.target.value?.takeIf { it.packageName == packageName }?.let { phoneRuntime.copyUser(it.userId) }
            if (!p.audio.unmute(packageName, user)) EzerLog.w(TAG, "could not restore sound of $packageName from pip takeover")
        }
        override fun muteAgain(packageName: String) {
            val p = phone ?: return
            val user = p.screen.target.value?.takeIf { it.packageName == packageName }?.let { phoneRuntime.copyUser(it.userId) }
            if (!p.audio.muteAgain(packageName, user)) EzerLog.w(TAG, "could not mute again $packageName from pip takeover")
        }
        override fun watchInput(packageName: String) {
            counting?.cancel()
            val c = HandoverActivityCounter(packageName).also { counter = it }
            val a11y = phone?.a11y ?: return
            counting = side.launch(start = CoroutineStart.UNDISPATCHED) {
                a11y.eventsFor(Display.DEFAULT_DISPLAY).collect { e ->
                    c.onEvent(Display.DEFAULT_DISPLAY, e.packageName, e.eventType, e.className, e.eventTime, e.windowId to e.source?.hashCode())
                }
            }
        }
        override suspend fun handoverActivity(): HandoverActivity? {
            val c = counter ?: return null
            val pm = service.packageManager
            val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(c.packageName, 0)).toString() }.getOrNull()
            return HandoverActivity(c.inputCount, stoppedAt(phone?.a11y?.let { phoneRuntime.mainWindowTitle(it, c.packageName) }, label, c.lastActivity))
        }
        override fun stopWatching() {
            counting?.cancel()
            counting = null
            counter = null
        }
        override suspend fun resume(result: HandBack) { inbox.send(RunInput.HandBack(result)) }
        override fun cancel() { inbox.cancel() }

        override suspend fun showWeb(reason: String, key: Int): Boolean? {
            val w = webStack ?: return null
            if (tools.surface != WEB) return null
            val message = takeoverMessage(runState._state.value)
            return withContext(Dispatchers.Main) {
                w.showForTakeover(reason, message, key, webTakeoverActions(service, key, this@assembleTakeover.key)) { takeover?.waitKey }
            }
        }

        override fun webBusy() = WebHandover.loginOpen

        override suspend fun returnWeb(loggedIn: Boolean): HandoverActivity? =
            webStack?.let { w -> withContext(Dispatchers.Main) { w.returnFromTakeover(loggedIn) } }
    }, side, queue = service.takeoverQueue, remind = { service.refreshNotifications(this@assembleTakeover) })
    takeover = handover
    handoverRef = handover

    side.launch {
        agent.state.collect {
            if (it == TaskState.Idle) return@collect
            if (it is TaskState.Running && it.preview != null && (gate?.movedAwayPending == true || gate?.userOnPagePending == true || manualControl.state.value != com.shlok.ezer.core.engine.run.ManualControl.State.Automatic)) return@collect
            val previous = runState._state.value as? TaskState.Running
            if (it is TaskState.Running && previous != null && previous.preview != it.preview &&
                previous.copy(preview = it.preview) == it) {
                synchronized(runState.publishLock) { if (!runState.ended) runState.setState(it) }
                return@collect
            }
            handover.onState(it)
            publish(it)
            env.evalHooks.answerFor(it)?.let { answer -> agent.answerInput(answer) }
            env.evalHooks.decisionFor(it)?.let { approved -> agent.answerConfirmation(approved) }
        }
    }
    side.launch {
        agent.waitsForModel.collect { waits ->
            val now = agent.state.value as? TaskState.Running ?: return@collect
            val shown = runState._state.value as? TaskState.Running ?: return@collect
            if (waits) publish(shown.copy(narration = S.taskEngine.waitingForModelLimit, progress = null, preview = null))
            else if (shown.narration == S.taskEngine.waitingForModelLimit) publish(now)
        }
    }
    side.launch { service.takeoverQueue.changes.collect { service.refreshNotifications(this@assembleTakeover) } }
    side.launch {
        combine(handover.stage, handover.problem) { stage, _ -> stage }.collect {
            runState._takeoverStage.value = it
            service.refreshNotifications(this@assembleTakeover)
        }
    }
}

internal fun TaskRun.askPeer(): com.shlok.ezer.core.run.ChannelPeer? = channelPeer ?: if (provenance.origin == RunOrigin.Trigger) {
    runCatching {
        (service.applicationContext as? ChannelTaskAccess.Owner)?.channelTaskAccess?.firstOwnerTarget()
    }.getOrNull()
} else null

private fun webTakeoverActions(context: Context, waitKey: Int, runKey: String?): (WebHandover.Action) -> Unit = { action ->
    when (action) {
        WebHandover.Action.HandBack, WebHandover.Action.Done -> TaskService.handBack(context, waitKey, runKey)
        WebHandover.Action.FinishedMyself -> TaskService.finishedMyself(context, waitKey, runKey)
        WebHandover.Action.Cancel -> TaskService.cancel(context, runKey)
        WebHandover.Action.PutAside -> TaskService.putAside(context, waitKey, runKey)
    }
}
