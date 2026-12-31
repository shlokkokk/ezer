package com.shlok.ezer.core.engine.assembly

import com.shlok.ezer.core.engine.channels.channelOwnerAgentTools
import com.shlok.ezer.core.assembly.CopyMediaToWorkspace
import com.shlok.ezer.core.calls.PhoneCallPort
import com.shlok.ezer.core.cap.appactions.APP_ACTIONS
import com.shlok.ezer.core.cap.appactions.AppActionsCapability
import com.shlok.ezer.core.cap.appactions.AppActionsGroup
import com.shlok.ezer.core.cap.appactions.AppActionsPort
import com.shlok.ezer.core.cap.audio.AUDIO
import com.shlok.ezer.core.engine.channels.ChannelOwnerPort
import com.shlok.ezer.core.cap.devicefiles.DEVICE_FILES
import com.shlok.ezer.core.engine.media.DeviceFilesCapability
import com.shlok.ezer.core.engine.media.DeviceFilesGroup
import com.shlok.ezer.core.cap.image.IMAGE
import com.shlok.ezer.core.engine.phone.AppPacing
import com.shlok.ezer.core.engine.phone.AppTempo
import com.shlok.ezer.core.engine.phone.PHONE
import com.shlok.ezer.core.engine.phone.PhoneCapability
import com.shlok.ezer.core.engine.phonedata.PhoneDataPort
import com.shlok.ezer.core.engine.root.RootPort
import com.shlok.ezer.core.cap.sandbox.SANDBOX_BUDGET_MS
import com.shlok.ezer.core.cap.transcribe.TRANSCRIBE
import com.shlok.ezer.core.cap.video.VIDEO
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.agent.batch.DO_STEPS_TOOL
import com.shlok.ezer.core.engine.agent.context.CoreSections
import com.shlok.ezer.core.engine.calls.PhoneCallsEngineCapability
import com.shlok.ezer.core.engine.channels.ChannelOwnerCapability
import com.shlok.ezer.core.engine.general.ViewPastScreens
import com.shlok.ezer.core.engine.general.ViewUserScreen
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.mcpclient.McpClientCapability
import com.shlok.ezer.core.engine.mcpclient.McpConnection
import com.shlok.ezer.core.engine.mcpclient.mcpAssemblyReason
import com.shlok.ezer.core.engine.media.AudioCapability
import com.shlok.ezer.core.engine.media.AudioGroup
import com.shlok.ezer.core.engine.media.ImageCapability
import com.shlok.ezer.core.engine.media.ImageGroup
import com.shlok.ezer.core.engine.media.TranscribeCapability
import com.shlok.ezer.core.engine.media.TranscribeGroup
import com.shlok.ezer.core.engine.media.VideoCapability
import com.shlok.ezer.core.engine.media.VideoGroup
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.engine.memory.ProfileStore
import com.shlok.ezer.core.engine.memory.TaskMemoryStore
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.miniapp.MINIAPP
import com.shlok.ezer.core.engine.miniapp.MiniAppCapability
import com.shlok.ezer.core.engine.miniapp.MiniAppGroup
import com.shlok.ezer.core.engine.phone.AppPacePlan
import com.shlok.ezer.core.engine.phone.OperatingPace
import com.shlok.ezer.core.engine.phone.PHONE_FAMILY
import com.shlok.ezer.core.engine.phone.PhoneGroup
import com.shlok.ezer.core.engine.phonedata.MediaImporter
import com.shlok.ezer.core.engine.phonedata.PHONE_DATA
import com.shlok.ezer.core.engine.phonedata.PhoneDataCapability
import com.shlok.ezer.core.engine.phonedata.PhoneDataGroup
import com.shlok.ezer.core.engine.proactive.NoticeSource
import com.shlok.ezer.core.engine.root.ROOT
import com.shlok.ezer.core.engine.root.RootCapability
import com.shlok.ezer.core.engine.root.RootGroup
import com.shlok.ezer.core.engine.sandbox.SandboxCapability
import com.shlok.ezer.core.engine.sandbox.SandboxNews
import com.shlok.ezer.core.engine.sandbox.SandboxTools
import com.shlok.ezer.core.engine.sandbox.ScreenshotFiles
import com.shlok.ezer.core.engine.screen.IdleScroll
import com.shlok.ezer.core.engine.screen.PlacePace
import com.shlok.ezer.core.engine.screen.session.Interfaces
import com.shlok.ezer.core.engine.screen.tools.ScreenTool
import com.shlok.ezer.core.engine.screen.user.UserScreenSource
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.skills.SkillFetch
import com.shlok.ezer.core.engine.tool.FormerNames
import com.shlok.ezer.core.engine.tool.PluginTool
import com.shlok.ezer.core.engine.web.PagePacing
import com.shlok.ezer.core.engine.web.WEB
import com.shlok.ezer.core.engine.web.WEB_FAMILY
import com.shlok.ezer.core.engine.web.WEB_ONLY_TOOLS
import com.shlok.ezer.core.engine.web.WebCapability
import com.shlok.ezer.core.engine.web.WebPort
import com.shlok.ezer.core.media.AudioPort
import com.shlok.ezer.core.media.ImagePort
import com.shlok.ezer.core.media.TranscribePort
import com.shlok.ezer.core.media.VideoGenerationPort
import com.shlok.ezer.core.media.VideoPort
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.person.PeoplePort
import com.shlok.ezer.core.run.ChildRunHost
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.run.record.RunRecords
import com.shlok.ezer.core.safety.gate.SecretText
import com.shlok.ezer.core.sandbox.SandboxPort
import com.shlok.ezer.core.sandbox.SandboxStatus
import com.shlok.ezer.core.screen.uistate.CoveredScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.vision.ImageOps
import com.shlok.ezer.core.engine.screen.sight.ModelImage
import com.shlok.ezer.core.screen.vision.VisionService
import com.shlok.ezer.core.search.WebFetch
import com.shlok.ezer.core.search.WebSearch
import com.shlok.ezer.core.self.SelfConfig
import com.shlok.ezer.core.self.SelfPort
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.NoSurfaces
import com.shlok.ezer.core.engine.tool.PluginCapability
import com.shlok.ezer.core.tool.PluginToolSpec
import com.shlok.ezer.core.tool.ScriptRunner
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.trigger.ScheduleAdmin
import com.shlok.ezer.core.trigger.Scheduled
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.workspace.DeviceFilesPort
import com.shlok.ezer.core.workspace.WorkspacePathCheck
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import com.shlok.ezer.core.engine.phonedata.MediaImporter as EngineMediaImporter
import com.shlok.ezer.core.engine.phone.AppTempo as PhoneTempo
import com.shlok.ezer.core.engine.screen.sight.VisionService as EngineVision

/** Makes the tools of one task from everything this phone and the user's settings offer. A part that is null does not exist for the task. */
fun toolDispatcher(
    screen: ScreenPort,
    visionEnabled: Boolean = false,
    
    skills: GuideCatalog? = null,
    
    recordFrames: Boolean = false,
    
    vision: VisionService? = null,
    
    web: WebPort? = null,
    
    workspacePath: ((String) -> WorkspacePathCheck)? = null,
    
    webPacing: () -> PagePacing = { PagePacing.Off },
    
    webPlacePace: (String) -> PlacePace = { host -> PlacePace.of(skills?.sitePace(host)) },
    
    webIdleScroll: () -> IdleScroll? = { null },
    
    appPacing: () -> AppPacing = { AppPacing.Off },
    
    appTempo: (String) -> AppTempo = { pkg -> AppTempo.of(skills?.appPace(pkg)) },
    
    appCapped: (String) -> Boolean = { pkg -> PlacePace.of(skills?.appPace(pkg)) == PlacePace.CAREFUL },
    
    appIdleScroll: () -> IdleScroll? = { null },
    
    stableRefs: Boolean = false,
    
    inlineScreen: Boolean = false,
    
    adaptiveVision: Boolean = false,
    
    deepLinks: Boolean = false,
    
    memory: MemoryStore? = null,
    profile: ProfileStore? = null,
    
    utterances: UserUtterances? = null,
    
    conversationId: String? = null,
    
    sandbox: SandboxPort? = null,
    
    workspace: () -> String = { "default" },
    
    onSandboxCommand: (String) -> Unit = {},
    
    onSandboxProgress: (String) -> Unit = {},
    
    onSandboxPreparing: () -> Unit = {},
    
    onSandboxScript: ((String) -> Unit)? = null,
    
    sandboxBudgetMs: Long = SANDBOX_BUDGET_MS,
    
    imageOps: ImageOps? = vision?.ops,
    
    runSpec: RunSpec = RunSpec(RunId("legacy"), "legacy", "legacy"),
    
    mcpServers: List<McpConnection> = emptyList(),
    
    scheduleTrigger: ((TriggerDefinition) -> Scheduled)? = null,
    scheduleAdmin: ScheduleAdmin? = null,
    childHost: ChildRunHost? = null,
    
    userScreens: UserScreenSource? = null,
    
    personalSkills: PersonalSkills? = null,
    
    selfConfig: SelfConfig? = null,
    
    runRecords: RunRecords? = null,
    
    audio: AudioPort? = null,
    
    audioSaveEnabled: Boolean = false,
    
    audioAskBeforeSave: Boolean = true,
    
    audioSpeakTool: Boolean = false,
    
    video: VideoPort? = null,
    
    videoGeneration: VideoGenerationPort? = null,
    
    videoMaxPerTask: Int = 1,
    
    videoDurationSec: Int = 5,
    videoAspect: String = "16:9",
    videoResolution: String = "720p",
    
    transcribe: TranscribePort? = null,
    
    transcribeProvider: (() -> TranscribePort?)? = null,
    
    image: ImagePort? = null,
    
    imageSaveEnabled: Boolean = false,
    
    imageAskBeforeSave: Boolean = true,
    
    imageMaxPerTask: Int = 8,
    
    root: RootPort? = null,
    
    webSearch: WebSearch? = null,
    
    webFetch: WebFetch? = null,
    
    self: SelfPort? = null,
    
    selfOperate: SelfPort? = null,
    phoneCalls: PhoneCallPort? = null,
    
    phoneData: PhoneDataPort? = null,
    
    mediaImporter: MediaImporter? = null,
    /** Null on a phone without app actions. */
    appActions: AppActionsPort? = null,
    
    taskMemory: TaskMemoryStore? = null,
    
    notices: NoticeSource? = null,
    
    deviceFiles: DeviceFilesPort? = null,
    
    channelOwner: ChannelOwnerPort? = null,
    
    pluginTools: List<PluginToolSpec> = emptyList(),
    
    pluginScriptRunner: ScriptRunner? = null,
    
    pluginArgsDir: File = File(System.getProperty("java.io.tmpdir"), "ezer-plugin-args"),
    
    miniapps: MiniAppPort? = null,
    
    skillFetch: SkillFetch? = null,
    /** Without it no message is held back because of a name. */
    people: PeoplePort? = null,
): ToolDispatcher {
    val rules = TaskRules(runSpec)
    val secrets = SecretText()
    val folders = deviceFiles?.takeIf { rules.opens(DEVICE_FILES) }
    val shots = sandbox?.takeIf { rules.keepsFiles() && it.status() !is SandboxStatus.Unsupported }?.let { ScreenshotFiles(it, workspace) }
    // Codes and passwords are painted over before a picture leaves the phone.
    val shown = (imageOps ?: ModelImage.installed)?.let { CoveredScreenPort(screen, secrets, it) } ?: screen
    val config = ToolConfig(
        visionEnabled = visionEnabled, skills = skills, recordFrames = recordFrames, vision = vision, inlineScreen = inlineScreen, adaptiveVision = adaptiveVision,
        memory = memory, profile = profile, utterances = utterances, conversationId = conversationId, imageOps = imageOps, scheduleTrigger = scheduleTrigger,
        scheduleAdmin = scheduleAdmin, runSpec = runSpec, childHost = childHost, userScreens = userScreens, personalSkills = personalSkills, selfConfig = selfConfig,
        runRecords = runRecords, webSearch = webSearch, self = self, selfOperate = selfOperate, saveScreenshot = shots?.let { s -> { path, png -> s.save(path, png) } },
        taskMemory = taskMemory, notices = notices, skillFetch = skillFetch, webFetch = webFetch,
        // Without the user's own words nobody can say whom they mean.
        people = people.takeIf { utterances != null }, secrets = secrets,
    )
    // The order is the one the model sees. A capability is only made when the task may use it.
    val parts = CapabilityList(rules).apply {
        add(PHONE) {
            PhoneCapability(shown, deepLinks, pacing = appPacing().forScreen(), appTempo = { pkg -> PhoneTempo.valueOf(appTempo(pkg).name) }, appCapped = appCapped,
                idle = appIdleScroll(), screenTools = ScreenTool.of(PHONE_FAMILY))
        }
        add(WEB) { WebCapability(web, workspacePath, pacing = webPacing(), pace = webPlacePace, idle = webIdleScroll(), screenTools = ScreenTool.of(WEB_FAMILY)) }
        add(SandboxCapability.ID) {
            val news = SandboxNews(onSandboxCommand, onSandboxProgress, onSandboxPreparing, onSandboxScript)
            SandboxCapability(sandbox, workspace, visionEnabled, news, folderAccess = folders != null, budgetMs = sandboxBudgetMs)
        }
        add(ChannelOwnerCapability.CHANNEL_OWNER, channelOwner) { ChannelOwnerCapability(it.forEngine()) }
        add(VIDEO, video) { VideoCapability(it, videoGeneration, videoMaxPerTask, videoDurationSec, videoAspect, videoResolution) }
        if (transcribe != null || transcribeProvider != null) add(TRANSCRIBE) { TranscribeCapability(transcribe, transcribeProvider) }
        add(AUDIO, audio) { AudioCapability(it, audioSaveEnabled, audioAskBeforeSave, audioSpeakTool) }
        add(IMAGE, image) { ImageCapability(it, imageSaveEnabled, imageAskBeforeSave, imageMaxPerTask) }
        add(ROOT, root) { RootCapability(it.forEngine()) }
        add(PhoneCallsEngineCapability.ID, phoneCalls) { PhoneCallsEngineCapability(it, runSpec.threadId, runSpec.preauthorizedCallNumber) }
        add(PHONE_DATA, phoneData) { data ->
            val media = mediaImporter?.let { importer -> EngineMediaImporter { id, space -> importer.import(id, space) } }
            PhoneDataCapability(data.forEngine(), media, if (media == null) emptyList() else listOf(CopyMediaToWorkspace))
        }
        // Null: nobody has looked yet whether an app offers any.
        add(APP_ACTIONS, appActions?.takeIf { it.known?.isEmpty() != true }) { AppActionsCapability(it, screen.appAccess) }
        add(DEVICE_FILES, folders) { DeviceFilesCapability(it, workspace) }
        add(MINIAPP, miniapps) { MiniAppCapability(it, runSpec) { name -> name in runSpec.goal } }
        if (pluginTools.isNotEmpty()) add(PluginTool.CAPABILITY, pluginScriptRunner) { runner -> PluginCapability(pluginTools.map { EngineAgentTool(PluginTool(it, runner, pluginArgsDir)) }) }
        mcpServers.forEach { server -> add("mcp:${server.endpoint.serverId}") { connected(server, it) } }
    }
    return assemble(parts.made, rules, config, stableRefs)
}

/** The capabilities of one task. When two have the same id, the first one counts. */
private class CapabilityList(private val rules: TaskRules) {
    val made = mutableListOf<Capability>()
    private val ids = mutableSetOf<String>()

    fun add(id: String, make: (id: String) -> Capability) {
        if (ids.add(id) && rules.opens(id)) made += make(id)
    }

    fun <T : Any> add(id: String, port: T?, make: (T) -> Capability) {
        if (port != null) add(id) { _ -> make(port) }
    }
}

/** Puts the tools of [capabilities] and those every task has into one list. */
internal fun assemble(capabilities: List<Capability>, rules: TaskRules, config: ToolConfig, stableRefs: Boolean): ToolDispatcher {
    val screens = capabilities.mapNotNull { it.surface }
    // The tools are made before the dispatcher that holds them, and ask it only once they run.
    lateinit var made: ToolDispatcher
    val general = GeneralTools(rules.run, config, capabilities) { made.ctx }.all()
    made = ToolDispatcher(
        capabilities, general + capabilities.flatMap { it.tools() }.filter { rules.allows(it) }, listOf(CoreSections) + capabilities, config,
        { task -> if (screens.isEmpty()) NoSurfaces else Interfaces.attach(task, screens, stableRefs, config.vision?.let { EngineVision.of(it) }) },
    )
    return made
}

/** A server that cannot be used costs only its own tools, and the model is told so. */
private fun connected(server: McpConnection, id: String): Capability = try {
    McpClientCapability(server, id)
} catch (e: Exception) {
    MissingServer(id, "MCP server '${server.endpoint.serverId}' could not be assembled: ${mcpAssemblyReason(e)}")
}

private class MissingServer(override val id: String, private val why: String) : Capability {
    override fun status() = CapabilityStatus.Unavailable(why)
    override fun tools(): List<AgentTool> = emptyList()
    override fun sections(env: PromptEnv) = listOf("$why. Its tools are unavailable; other capabilities remain available.")
}

/** Every tool there is, in the order the front desk is told about them. */
internal fun allTools(): List<AgentTool> = buildList {
    addAll(KnownGeneral.all.take(1) + listOf(ViewPastScreens, ViewUserScreen) + KnownGeneral.all.drop(1))
    addAll(ScreenTool.of(PHONE_FAMILY) + PhoneGroup.tools)
    addAll(ScreenTool.of(WEB_FAMILY) + WEB_ONLY_TOOLS)
    addAll(SandboxTools.all)
    listOf(AudioGroup.tools, TranscribeGroup.tools, ImageGroup.tools, VideoGroup.tools, MiniAppGroup.tools, RootGroup.tools).forEach(::addAll)
    addAll(PhoneCallsEngineCapability.tools())
    addAll(PhoneDataGroup.tools)
    addAll(AppActionsGroup.tools)
    add(CopyMediaToWorkspace)
    addAll(DeviceFilesGroup.tools)
    addAll(channelOwnerAgentTools)
}

fun knownTools(): ToolIndex = ToolIndex(allTools())
fun knownToolNames(): Set<String> = knownTools().names + DO_STEPS_TOOL
fun legacyNames(): FormerNames = FormerNames(knownTools().names)

/** For steps that were recorded earlier: a name from before finds the tool of today. */
fun recordedTools(): ToolIndex = legacyNames().let { former -> ToolIndex(allTools()) { former.resolve(it) } }

fun AppPacePlan.pagePacing(random: Random = Random.Default): PagePacing = if (global == OperatingPace.FAST) PagePacing.Off else PagePacing.human(random)
