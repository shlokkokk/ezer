package com.shlok.ezer.task

import com.shlok.ezer.cap.phone.setup.RootShell
import com.shlok.ezer.cap.root.RootCommands
import com.shlok.ezer.cap.sandbox.GrantedFolderFiles
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.cap.web.LazyWebPort
import com.shlok.ezer.cap.web.WebStack
import com.shlok.ezer.contracts.ChannelTaskAccess
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.assembly.pagePacing
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.run.ChildAgentRunner
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.engine.screen.IdleScroll
import com.shlok.ezer.core.engine.screen.PlacePace
import com.shlok.ezer.core.engine.web.WEB
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.run.record.HelperSteps
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.sandbox.SandboxStatus
import com.shlok.ezer.core.screen.vision.VisionService
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.i18n.TaskStatusCopy
import com.shlok.ezer.media.BitmapImageOps
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val DEVICE_FILES_CAPABILITY = "device_files"

internal fun allowsDeviceFiles(runSpec: RunSpec): Boolean {
    val capabilities = runSpec.capabilities
    return runSpec.provenance.ownerTask && runSpec.provenance.origin != RunOrigin.Child &&
        !runSpec.readOnly &&
        (capabilities == null || DEVICE_FILES_CAPABILITY in capabilities)
}

internal fun allowsFolderGrants(status: SandboxStatus, runSpec: RunSpec) =
    status !is SandboxStatus.Unsupported && allowsDeviceFiles(runSpec)

internal suspend fun TaskRun.assembleTools(a: RunAssembly, m: RunModels, ph: RunPhone, mem: RunMemory, rec: RunRecord, pr: RunPrompt, web: LazyWebPort?): RunTools {
    var webStack by a::webStack
    var dispatcher by a::dispatcher
    val resources = a.resources
    val side = a.side
    val model = m.model
    val vision = m.vision
    val visionFallbacks = m.visionFallbacks
    val appAccess = ph.appAccess
    val metrics = ph.metrics
    val pace = ph.pace
    val accessedPhone = ph.accessedPhone
    val speed = mem.speed
    val memory = mem.memory
    val taskMemory = mem.taskMemory
    val utterances = mem.utterances
    val catalog = mem.catalog
    val sink = rec.sink
    val userScreens = pr.userScreens
    val basePrompt = pr.basePrompt
    val personaLabel = pr.personaLabel
    val runSpec = pr.runSpec
    if (!conditionCheck && !guest) {
        val resultStore = (service.applicationContext as com.shlok.ezer.contracts.McpResultStoreFactory.Owner)
            .mcpResultStoreFactory.open(workspaceKey.wire)
        mcpConnections = com.shlok.ezer.settings.McpServerStore.of(service.application).connectionsFor(
            resources,
            resultStore,
            workspaceKey.wire,
        )
        mcpConnections?.failures?.takeIf { it.isNotEmpty() }?.let { failures ->
            val store = com.shlok.ezer.settings.McpServerStore.of(service.application)
            val names = store.servers.value.associate { it.id to it.name }
            (runState._state.value as? TaskState.Running)?.let {
                publish(it.copy(note = S.taskEngine.mcpServersRunFailed(servers = failures.joinToString(", ") { f -> names[f.first] ?: f.first })))
            }
        }
    }
    val allowed = OriginCapabilities.of(provenance)
    val pluginAccess = (service.applicationContext as? com.shlok.ezer.contracts.PluginTaskAccess.Owner)?.pluginTaskAccess
    val pluginRunner = pluginAccess?.scriptRunner()
    val pluginTools = pluginAccess?.toolSpecs().orEmpty()
    val promptTransform: suspend (String) -> String = pluginAccess?.promptTransform { model.name } ?: { it }
    val miniApps = runCatching {
        val apps = (service.applicationContext as? com.shlok.ezer.contracts.MiniAppsAccess.Owner)?.miniAppsAccess
        if (apps?.toolsWanted(conditionCheck) == true) apps.taskPort(this::addMiniApp) else null
    }.onFailure { EzerLog.w(TaskRun.TAG, "mini apps unavailable for this task", it) }.getOrNull()
    val searchSettings = com.shlok.ezer.settings.WebSearchSettings.get(service)
    val visionService = vision?.let {
        VisionService(it, BitmapImageOps, fallbacks = visionFallbacks, onModelSwitch = { from, to, _ ->
            sink.event(RunEvent.State(System.currentTimeMillis(), "vision_fallback", "${from.name} -> ${to.name}"))
        })
    }
    val approvals = com.shlok.ezer.core.engine.action.ApprovalPolicy.inherited(a.approvals(this), provenance)
    val childRunner = if (allowed.childAgents && web != null) ChildAgentRunner(
        create = { childSpec, childResources ->
            val childWeb = if (childSpec.parallelChild) {
                WebStack.childPort(service, childSpec.id.value, metrics.widthPixels, metrics.heightPixels,
                    metrics.densityDpi, childResources, env.evalHooks.webAssetLoaders)
            } else web
            val childTools = toolDispatcher(accessedPhone, model.capabilities.vision,
                web = childWeb, webPacing = { pace.pagePacing() }, webPlacePace = { PlacePace.of(catalog.sitePace(it)) },
                webIdleScroll = { IdleScroll(Random.Default) },
                appPacing = { pace.appPacing() }, appTempo = { pace.of(it).tempo }, appCapped = { pace.capped(it) }, appIdleScroll = { IdleScroll(Random.Default) },
                vision = visionService, imageOps = BitmapImageOps,
                sandbox = sandbox, workspace = { workspaceKey.wire }, runSpec = childSpec,
                conversationId = conversationId, inlineScreen = speed.inlineScreen,
                stableRefs = speed.inlineScreen, deepLinks = speed.deepLinks,
                adaptiveVision = speed.adaptiveVision,
                webSearch = searchSettings.service(), webFetch = searchSettings.fetch(),
                miniapps = miniApps)
            childTools.manualControl = manualControl
            AgentLoop(model, childTools, basePrompt, maxSteps = childSpec.stepBudget ?: AgentLoop.UNLIMITED_STEPS,
                confirmations = ConfirmationGate(), approvals = approvals, sink = HelperSteps(sink),
                promptTransform = promptTransform,
                gate = gate?.let { g -> stepGate(ph, g) { childTools.surface } } ?: {}, selfPackage = service.packageName,
                reviewFinalAnswer = false, flags = speed, outwardPacing = pace.outwardPacing(), personaLabel = personaLabel)
        },
        store = FileChildRunStore.of(service.application),
        ownerAlive = { job?.isActive == true },
    ).also { children = it } else null
    val selfPort = if (allowed.selfPort && !conditionCheck) {
        com.shlok.ezer.contracts.SelfPortOwner.ofOrNull(service.application)?.selfPort(conversationId, key)
    } else null
    val deviceImports = if (allowed.deviceImports && !runSpec.readOnly) {
        DeviceWorkspaceImports(SandboxDirs(service), sandbox::freeBytes, DeviceImportStore.get(service),
            resolveWorkspace = { workspaceKey }, conversationIdFor = { conversationId })
    } else null
    val folders = if (allowsFolderGrants(sandbox.status(), runSpec)) sandbox.folderFiles as? GrantedFolderFiles else null
    val mediaImports = deviceImports ?: if (!runSpec.readOnly) {
        DeviceWorkspaceImports(SandboxDirs(service), sandbox::freeBytes, DeviceImportStore.get(service),
            resolveWorkspace = { workspaceKey }, conversationIdFor = { conversationId })
    } else null
    val phoneData = com.shlok.ezer.cap.phonedata.AndroidPhoneData.of(service.application)
    val tools = toolDispatcher(accessedPhone, model.capabilities.vision, catalog, recordFrames = true,
        vision = visionService,
        phoneData = phoneData.takeIf { !conditionCheck },
        appActions = com.shlok.ezer.cap.appactions.AndroidAppActions.of(service.application).takeIf { !conditionCheck },
        mediaImporter = mediaImports?.takeIf { !conditionCheck }?.let { imports ->
            com.shlok.ezer.core.engine.phonedata.MediaImporter { id, workspace ->
                val (uri, name) = phoneData.mediaSource(id)
                imports.fromMedia(uri.toString(), name, workspace) {
                    service.contentResolver.openInputStream(uri) ?: throw java.io.FileNotFoundException(id)
                }
            }
        },
        phoneCalls = if (!conditionCheck) com.shlok.ezer.contracts.PhoneCallPortOwner.ofOrNull(service.application)?.activeCallPortOrNull() else null,
        selfConfig = com.shlok.ezer.settings.SelfConfigImpl(
            FeatureFlags.get(service),
            (service.applicationContext as com.shlok.ezer.contracts.CapsuleModeAccess.Owner).capsuleModeAccess,
        ),
        stableRefs = speed.inlineScreen, inlineScreen = speed.inlineScreen,
        adaptiveVision = speed.adaptiveVision,
        deepLinks = speed.deepLinks, memory = memory, profile = if (memory != null) memoryRuntime.profile() else null,
        taskMemory = taskMemory,
        utterances = utterances, conversationId = conversationId, people = people(provenance),
        web = web,
        webPacing = { pace.pagePacing() },
        webIdleScroll = { IdleScroll(Random.Default) },
        appPacing = { pace.appPacing() },
        appTempo = { pace.of(it).tempo },
        appCapped = { pace.capped(it) },
        appIdleScroll = { IdleScroll(Random.Default) },
        workspacePath = web?.let { { p: String -> sandbox.uploadCheck(workspaceKey, p) } },
        sandbox = sandbox, workspace = { workspaceKey.wire },
        deviceFiles = deviceImports?.takeIf { allowsDeviceFiles(runSpec) }?.let { imports ->
            AndroidDeviceFiles(phoneServices.hub, com.shlok.ezer.settings.DeviceDirectoryStore.get(service), imports, folders)
        },
        audio = audioPort,
        image = imagePort,
        imageSaveEnabled = true,
        imageAskBeforeSave = false,
        imageMaxPerTask = com.shlok.ezer.settings.ImageSettingsState.MAX_PER_TASK,
        video = videoPort,
        videoGeneration = videoGenerationPort,
        videoMaxPerTask = com.shlok.ezer.settings.VideoSettingsState.MAX_PER_TASK,
        videoDurationSec = com.shlok.ezer.settings.VideoSettingsState.DEFAULT_DURATION_SEC,
        videoAspect = com.shlok.ezer.settings.VideoSettingsState.DEFAULT_ASPECT,
        videoResolution = com.shlok.ezer.settings.VideoSettingsState.DEFAULT_RESOLUTION,
        transcribeProvider = ::transcribePort,
        audioSaveEnabled = true,
        audioAskBeforeSave = false,
        audioSpeakTool = audioSettings.state.value.speakTool,
        onSandboxCommand = { phoneRuntime.sandboxNote(TaskStatusCopy.sandboxCommand(it, phoneRuntime.sandboxOnline(), com.shlok.ezer.cap.sandbox.BridgeProtocol::cleanProgress)) },
        onSandboxProgress = { phoneRuntime.sandboxNote(TaskStatusCopy.sandboxProgress(it, phoneRuntime.sandboxOnline(), com.shlok.ezer.cap.sandbox.BridgeProtocol::cleanProgress)) },
        onSandboxPreparing = { phoneRuntime.sandboxNote(TaskStatusCopy.RUNTIME_PREPARING) },
        onSandboxScript = { phoneRuntime.sandboxNote(TaskStatusCopy.sandboxScript(phoneRuntime.sandboxOnline())) },
        imageOps = BitmapImageOps, runSpec = runSpec,
        userScreens = userScreens,
        scheduleTrigger = when {
            !allowed.schedule -> null
            provenance.origin != RunOrigin.Channel -> { trigger -> TriggerRuntime.schedule(service, trigger) }
            else -> channelPeer?.let { peer -> { trigger -> TriggerRuntime.schedule(service, trigger.copy(channelPeer = peer)) } }
        },
        scheduleAdmin = if (allowed.scheduleAdmin) LocalScheduleAdmin(service) else null,
        childHost = childRunner,
        personalSkills = memoryRuntime.skills(),
        skillFetch = memoryRuntime.skillFetch,
        runRecords = com.shlok.ezer.record.RunRecordStore.of(service.application).reader(),
        notices = if (allowed.notices && !conditionCheck && FeatureFlags.get(service).proactive()) {
            com.shlok.ezer.contracts.ProactiveNoticeOwner.ofOrNull(service.application)?.noticeSource()
        } else null,
        channelOwner = if (allowed.channelOwner && !conditionCheck) {
            (service.applicationContext as? ChannelTaskAccess.Owner)?.channelTaskAccess?.ownerPort(key)
        } else null,
        mcpServers = mcpEndpoints(),
        webSearch = searchSettings.service(),
        webFetch = searchSettings.fetch(),
        root = phoneServices.shellManager.root.takeIf { !conditionCheck && it.commandsAllowed() }
            ?.let { r -> RootCommands(RootShell::su, r::commandsAllowed) { a -> if (a == null) r.suGone() else r.commandsDenied(a) } },
        self = selfPort,
        selfOperate = selfPort,
        pluginTools = pluginTools, pluginScriptRunner = pluginRunner,
        pluginArgsDir = java.io.File(service.cacheDir, "plugin-args"),
        miniapps = miniApps)
    dispatcher = tools
    tools.manualControl = manualControl
    manualTargetNow = target@{
        if (stopPressed || job?.isActive != true || takeover?.handedOver == true) return@target null
        val frame = runState._frames.value ?: return@target null
        if (dispatcher?.surface == WEB) {
            val stack = webStack ?: return@target null
            val tab = stack.pool.current(key) ?: return@target null
            if (!runState._webOpen.value || stack.handedOver || stack.onBorrowedTab) return@target null
            TaskRun.ManualTarget(stack.screen, "web:${tab.id}", frame.width, frame.height, stack.host.width, stack.host.height)
        } else {
            val p = phone ?: return@target null
            val display = p.display.current ?: return@target null
            if (runState._webOpen.value || !a.previewAllowed()) return@target null
            TaskRun.ManualTarget(accessedPhone, "phone:${display.displayId}", frame.width, frame.height, display.width, display.height)
        }
    }
    side.launch { manualControl.state.collect { loop?.state?.value?.let(::publish) } }
    return RunTools(promptTransform, tools)
}

/** Nobody waits for a plan at night, so what is unclear then stays open until the user answers. */
private fun TaskRun.people(provenance: com.shlok.ezer.core.run.RunProvenance): AndroidPeople? {
    if (!provenance.ownerTask) return null
    if (provenance.origin != RunOrigin.Trigger) return AndroidPeople(service)
    return AndroidPeople(service, leave = { open ->
        LatePeople(service.applicationContext).add(open.copy(goal = goal, threadId = conversationId,
            triggerId = triggerWindowKey?.let { TriggerRuntime.plan(service, it)?.id }, at = System.currentTimeMillis()), channelPeer)
    })
}
