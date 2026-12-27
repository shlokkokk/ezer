package com.shlok.ezer.core.assembly

import com.shlok.ezer.core.agent.CoreSections
import com.shlok.ezer.core.agent.DO_STEPS_TOOL
import com.shlok.ezer.core.cap.phone.AppPacing
import com.shlok.ezer.core.cap.phone.AppTempo
import com.shlok.ezer.core.cap.phone.PHONE
import com.shlok.ezer.core.cap.phone.PhoneCapability
import com.shlok.ezer.core.cap.root.RootPort
import com.shlok.ezer.core.cap.sandbox.SANDBOX
import com.shlok.ezer.core.cap.sandbox.SANDBOX_BUDGET_MS
import com.shlok.ezer.core.sandbox.SandboxPort
import com.shlok.ezer.core.cap.devicefiles.DEVICE_FILES
import com.shlok.ezer.core.cap.devicefiles.DeviceFilesCapability
import com.shlok.ezer.core.cap.devicefiles.DeviceFilesGroup
import com.shlok.ezer.core.cap.web.WEB
import com.shlok.ezer.core.cap.web.WebCapability
import com.shlok.ezer.core.cap.web.WebGroup
import com.shlok.ezer.core.cap.web.WebPort
import com.shlok.ezer.core.safety.gate.SecretText
import com.shlok.ezer.core.screen.uistate.CoveredScreenPort
import com.shlok.ezer.core.screen.vision.ModelImage
import com.shlok.ezer.core.screen.uistate.IdleScroll
import com.shlok.ezer.core.cap.web.PagePacing
import com.shlok.ezer.core.screen.uistate.PlacePace
import com.shlok.ezer.core.cap.mcp.McpConnection
import com.shlok.ezer.core.tool.PluginCapability
import com.shlok.ezer.core.tool.PluginScriptTool
import com.shlok.ezer.core.tool.PluginToolSpec
import com.shlok.ezer.core.tool.ScriptRunner
import com.shlok.ezer.core.general.GeneralGroup
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.run.record.RunRecords
import com.shlok.ezer.core.engine.memory.ProfileStore
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.LegacyNames
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.screen.vision.ImageOps
import com.shlok.ezer.core.screen.vision.VisionService
import com.shlok.ezer.core.workspace.WorkspacePathCheck
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.trigger.Scheduled
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.ScheduleAdmin
import com.shlok.ezer.core.run.ChildRunHost
import com.shlok.ezer.core.screen.user.UserScreenSource
import java.io.File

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
    
    selfConfig: com.shlok.ezer.core.engine.self.SelfConfig? = null,
    
    runRecords: RunRecords? = null,
    
    audio: com.shlok.ezer.core.media.AudioPort? = null,
    
    audioSaveEnabled: Boolean = false,
    
    audioAskBeforeSave: Boolean = true,
    
    audioSpeakTool: Boolean = false,
    
    video: com.shlok.ezer.core.media.VideoPort? = null,
    
    videoGeneration: com.shlok.ezer.core.media.VideoGenerationPort? = null,
    
    videoMaxPerTask: Int = 1,
    
    videoDurationSec: Int = 5,
    videoAspect: String = "16:9",
    videoResolution: String = "720p",
    
    transcribe: com.shlok.ezer.core.media.TranscribePort? = null,
    
    transcribeProvider: (() -> com.shlok.ezer.core.media.TranscribePort?)? = null,
    
    image: com.shlok.ezer.core.media.ImagePort? = null,
    
    imageSaveEnabled: Boolean = false,
    
    imageAskBeforeSave: Boolean = true,
    
    imageMaxPerTask: Int = 8,
    
    root: RootPort? = null,
    
    webSearch: com.shlok.ezer.core.search.WebSearch? = null,
    
    webFetch: com.shlok.ezer.core.search.WebFetch? = null,
    
    self: com.shlok.ezer.core.engine.self.SelfPort? = null,
    
    selfOperate: com.shlok.ezer.core.engine.self.SelfPort? = null,
    phoneCalls: com.shlok.ezer.core.calls.PhoneCallPort? = null,
    
    phoneData: com.shlok.ezer.core.cap.phonedata.PhoneDataPort? = null,
    
    mediaImporter: com.shlok.ezer.core.cap.phonedata.MediaImporter? = null,
    /** Null on a phone without app actions. */
    appActions: com.shlok.ezer.core.cap.appactions.AppActionsPort? = null,
    
    taskMemory: com.shlok.ezer.core.engine.memory.TaskMemoryStore? = null,
    
    notices: com.shlok.ezer.core.engine.proactive.NoticeSource? = null,
    
    deviceFiles: com.shlok.ezer.core.workspace.DeviceFilesPort? = null,
    
    channelOwner: com.shlok.ezer.core.cap.channel.ChannelOwnerPort? = null,
    
    pluginTools: List<PluginToolSpec> = emptyList(),
    
    pluginScriptRunner: ScriptRunner? = null,
    
    pluginArgsDir: File = File(System.getProperty("java.io.tmpdir"), "ezer-plugin-args"),
    
    miniapps: com.shlok.ezer.core.miniapp.MiniAppPort? = null,
    
    skillFetch: com.shlok.ezer.core.engine.skills.SkillFetch? = null,
    /** Without it no message is held back because of a name. */
    people: com.shlok.ezer.core.person.PeoplePort? = null,
): ToolDispatcher {
    val phoneFiles = deviceFiles?.takeIf {
        runSpec.provenance.ownerTask && runSpec.provenance.origin != com.shlok.ezer.core.run.RunOrigin.Child &&
            !runSpec.readOnly && (runSpec.capabilities == null || DEVICE_FILES in runSpec.capabilities)
    }
    val screenshotStore = sandbox?.takeIf {
        it.status() !is com.shlok.ezer.core.sandbox.SandboxStatus.Unsupported &&
            !runSpec.readOnly && runSpec.provenance.origin != com.shlok.ezer.core.run.RunOrigin.Child &&
            (runSpec.capabilities == null || "sandbox" in runSpec.capabilities)
    }?.let { com.shlok.ezer.core.engine.sandbox.ScreenshotFiles(it, workspace) }
    val secrets = SecretText()
    val config = ToolConfig(visionEnabled, skills, recordFrames, vision, inlineScreen, adaptiveVision, memory, profile, utterances, conversationId,
        imageOps, scheduleTrigger, scheduleAdmin, runSpec, childHost, userScreens, personalSkills, selfConfig, runRecords, webSearch, self, selfOperate,
        screenshotStore?.let { store -> { path, png -> store.save(path, png) } }, taskMemory = taskMemory, notices = notices, skillFetch = skillFetch, webFetch = webFetch,
        people = people.takeIf { utterances != null }, secrets = secrets)
    val shownScreen = (imageOps ?: ModelImage.installed)?.let { CoveredScreenPort(screen, secrets, it) } ?: screen
    val providers: List<CapabilityProvider> = listOf(
        object : CapabilityProvider {
            override val id = com.shlok.ezer.core.engine.phone.PHONE
            override fun open(spec: RunSpec) = com.shlok.ezer.core.engine.phone.PhoneCapability(
                shownScreen,
                deepLinks,
                pacing = appPacing().let { p ->
                    fun AppPacing.Limits.engine() = com.shlok.ezer.core.engine.phone.AppPacing.Limits(
                        sameScreenMs, newScreenMs, readMsPerChar, maxReadMs, pauseChance, pauseMs, maxDwellMs, idleScroll,
                    )
                    com.shlok.ezer.core.engine.phone.AppPacing(
                        if (p.paced) kotlin.random.Random.Default else null,
                        p.limits.engine(),
                        p.careful.engine(),
                        p.screenCap,
                    )
                },
                appTempo = { pkg -> com.shlok.ezer.core.engine.phone.AppTempo.valueOf(appTempo(pkg).name) },
                appCapped = appCapped,
                idle = appIdleScroll(),
                screenTools = com.shlok.ezer.core.engine.screen.tools.ScreenTool.of(com.shlok.ezer.core.engine.phone.PHONE_FAMILY),
            )
        },
        object : CapabilityProvider {
            override val id = com.shlok.ezer.core.engine.web.WEB
            override fun open(spec: RunSpec) = com.shlok.ezer.core.engine.web.WebCapability(
                web?.let(::LegacyWebPortAdapter),
                workspacePath,
                pacing = webPacing().let { p ->
                    fun com.shlok.ezer.core.cap.web.PagePacing.Limits.engine() = com.shlok.ezer.core.engine.web.PagePacing.Limits(
                        firstDwellMs, perPageMs.first..perPageMs.second, maxDwellMs, windowMs, pageCap,
                    )
                    if (!p.paced) com.shlok.ezer.core.engine.web.PagePacing.Off
                    else com.shlok.ezer.core.engine.web.PagePacing.human(limits = p.limits.engine(), careful = p.careful.engine())
                },
                pace = webPlacePace,
                idle = webIdleScroll(),
                screenTools = com.shlok.ezer.core.engine.screen.tools.ScreenTool.of(com.shlok.ezer.core.engine.web.WEB_FAMILY),
            )
        },
        object : CapabilityProvider {
            override val id = com.shlok.ezer.core.engine.sandbox.SandboxCapability.ID
            override fun open(spec: RunSpec) = com.shlok.ezer.core.engine.sandbox.SandboxCapability(
                sandbox,
                workspace,
                visionEnabled,
                com.shlok.ezer.core.engine.sandbox.SandboxNews(onSandboxCommand, onSandboxProgress, onSandboxPreparing, onSandboxScript),
                folderAccess = phoneFiles != null,
                budgetMs = sandboxBudgetMs,
            )
        },
        object : CapabilityProvider {
            override val id = com.shlok.ezer.core.engine.channels.ChannelOwnerCapability.CHANNEL_OWNER
            override fun open(spec: RunSpec) =
                channelOwner?.let { port ->
                    com.shlok.ezer.core.engine.channels.ChannelOwnerCapability(
                        object : com.shlok.ezer.core.engine.channels.ChannelOwnerPort {
                            override fun channels() = port.channels()
                            override suspend fun send(text: String, channel: String?) = port.send(text, channel).let { r ->
                                com.shlok.ezer.core.engine.channels.ChannelOwnerResult(
                                    com.shlok.ezer.core.engine.channels.ChannelOwnerResult.Status.valueOf(r.status.name),
                                    r.message,
                                )
                            }
                        },
                    )
                }
        },
    ) + listOfNotNull(video?.let { port ->
        object : CapabilityProvider {
            override val id = com.shlok.ezer.core.cap.video.VIDEO
            override fun open(spec: RunSpec) = com.shlok.ezer.core.engine.media.VideoCapability(port, videoGeneration, videoMaxPerTask, videoDurationSec, videoAspect, videoResolution)
        }
    }) + listOfNotNull(if (transcribe != null || transcribeProvider != null) {
        object : CapabilityProvider {
            override val id = com.shlok.ezer.core.cap.transcribe.TRANSCRIBE
            override fun open(spec: RunSpec) = com.shlok.ezer.core.engine.media.TranscribeCapability(transcribe, transcribeProvider)
        }
    } else null) + listOfNotNull(audio?.let { port ->
        object : CapabilityProvider {
            override val id = com.shlok.ezer.core.cap.audio.AUDIO
            override fun open(spec: RunSpec) = com.shlok.ezer.core.engine.media.AudioCapability(port, audioSaveEnabled, audioAskBeforeSave, audioSpeakTool)
        }
    }) + listOfNotNull(image?.let { port ->
        object : CapabilityProvider {
            override val id = com.shlok.ezer.core.cap.image.IMAGE
            override fun open(spec: RunSpec) = com.shlok.ezer.core.engine.media.ImageCapability(
                port, imageSaveEnabled, imageAskBeforeSave, imageMaxPerTask,
            )
        }
    }) + listOfNotNull(root?.let { port ->
        object : CapabilityProvider {
            override val id = com.shlok.ezer.core.engine.root.ROOT
            override fun open(spec: RunSpec) = com.shlok.ezer.core.engine.root.RootCapability(
                object : com.shlok.ezer.core.engine.root.RootPort {
                    override suspend fun run(command: String, timeoutMs: Long) = when (val r = port.run(command, timeoutMs)) {
                        is com.shlok.ezer.core.cap.root.RootRun.Done -> com.shlok.ezer.core.engine.root.RootRun.Done(
                            r.exitCode, r.timedOut, r.stdout, r.stderr, r.droppedBytes, r.durationMs,
                        )
                        com.shlok.ezer.core.cap.root.RootRun.Denied -> com.shlok.ezer.core.engine.root.RootRun.Denied
                        com.shlok.ezer.core.cap.root.RootRun.NoAnswer -> com.shlok.ezer.core.engine.root.RootRun.NoAnswer
                        com.shlok.ezer.core.cap.root.RootRun.Unavailable -> com.shlok.ezer.core.engine.root.RootRun.Unavailable
                    }
                },
            )
        }
    }, phoneCalls?.let { port ->
        object : CapabilityProvider {
            override val id = "calls"
            override fun open(spec: RunSpec) = com.shlok.ezer.core.engine.calls.PhoneCallsEngineCapability(port, spec.threadId, spec.preauthorizedCallNumber)
        }
    }, phoneData?.let { port ->
        object : CapabilityProvider {
            override val id = com.shlok.ezer.core.engine.phonedata.PHONE_DATA
            override fun open(spec: RunSpec): com.shlok.ezer.core.engine.phonedata.PhoneDataCapability {
                val adaptedPort = object : com.shlok.ezer.core.engine.phonedata.PhoneDataPort {
                    override suspend fun read(kind: String, args: kotlinx.serialization.json.JsonObject) = port.read(kind, args)
                    override suspend fun write(kind: String, args: kotlinx.serialization.json.JsonObject) = port.write(kind, args)
                    override suspend fun sendSms(to: String, text: String, sim: String?) = port.sendSms(to, text, sim)
                }
                val adaptedMedia = mediaImporter?.let { importer ->
                    com.shlok.ezer.core.engine.phonedata.MediaImporter { id, ws -> importer.import(id, ws) }
                }
                return com.shlok.ezer.core.engine.phonedata.PhoneDataCapability(
                    adaptedPort, adaptedMedia, if (adaptedMedia != null) listOf(CopyMediaToWorkspace) else emptyList(),
                )
            }
        }
    }, appActions?.takeIf { it.known?.isEmpty() != true }?.let { port ->
        object : CapabilityProvider {
            override val id = com.shlok.ezer.core.cap.appactions.APP_ACTIONS
            override fun open(spec: RunSpec) = com.shlok.ezer.core.cap.appactions.AppActionsCapability(port, screen.appAccess)
        }
    }, phoneFiles?.let { port ->
        object : CapabilityProvider {
            override val id = DEVICE_FILES
            override fun open(spec: RunSpec) = com.shlok.ezer.core.engine.media.DeviceFilesCapability(port, workspace)
        }
    }, miniapps?.let { port ->
        object : CapabilityProvider {
            override val id = com.shlok.ezer.core.engine.miniapp.MINIAPP
            override fun open(spec: RunSpec) = com.shlok.ezer.core.engine.miniapp.MiniAppCapability(port, spec) { name -> name in spec.goal }
        }
    }, pluginScriptRunner?.takeIf { pluginTools.isNotEmpty() }?.let { runner ->
        object : CapabilityProvider {
            override val id = "plugin"
            override fun open(spec: RunSpec) = PluginCapability(pluginTools.map { PluginScriptTool(it, runner, pluginArgsDir) })
        }
    }) + mcpServers.map(::McpClientProvider)
    return RunAssembler(providers).assemble(runSpec, config, stableRefs, FORMER_PREFIX, RENAMED, RETIRED, MOVED)
}

private val FORMER_PREFIX = mapOf(PHONE to "", WEB to "browser_")

private val SCREEN_VERBS_MOVED = mapOf(
    "dump_elements" to "list_elements", "locate_on_screen" to "find_visually",
    "screen_description" to "describe", "check_screen" to "diagnose",
)

private val RENAMED = mapOf("web_wait_for" to "browser_wait") +
    SCREEN_VERBS_MOVED.flatMap { (old, now) -> listOf(PHONE, WEB).map { "${it}_$now" to old } }

private val MOVED: Map<String, List<String>> = mapOf(
    "find_skills" to listOf("knowledge_search", "skill_search"),
    "skill_view" to listOf("knowledge_read", "skill_read"),
    "run_script" to listOf("run_bundled_script"),
    "report_barrier" to listOf("handle_obstacle"),
    "report_failure" to listOf("end_not_done"),
    "request_input" to listOf("ask_user"),
    "user_takeover" to listOf("hand_to_user"),
    "recall_screenshot" to listOf("view_past_screens"),
    "list_folder_files" to listOf("list_device_files"),
    "list_device_directory_hints" to listOf("list_device_files"),
) + SCREEN_VERBS_MOVED.flatMap { (old, now) -> listOf(PHONE, WEB).map { "${it}_$old" to listOf("${it}_$now") } }

private val RETIRED = mapOf(
    "finish" to "reply to the user with your answer as text, without calling any tool",
    "phone_ask_app_ai" to "read the app's own screens yourself (asking an app's built-in AI assistant is no longer available)",
)

fun legacyNames(): LegacyNames =
    LegacyNames(knownTools(), FORMER_PREFIX, RENAMED, retired = RETIRED, moved = MOVED)

fun recordedTools(): ToolIndex = legacyNames().let { legacy -> ToolIndex(allTools()) { legacy.resolve(it) } }

internal fun allTools(): List<AgentTool> =
    GeneralGroup.tools + (com.shlok.ezer.core.engine.screen.tools.ScreenTool.of(com.shlok.ezer.core.engine.phone.PHONE_FAMILY) + com.shlok.ezer.core.engine.phone.PhoneGroup.tools) + (com.shlok.ezer.core.engine.screen.tools.ScreenTool.of(com.shlok.ezer.core.engine.web.WEB_FAMILY) + com.shlok.ezer.core.engine.web.WEB_ONLY_TOOLS) + com.shlok.ezer.core.engine.sandbox.SandboxTools.all + com.shlok.ezer.core.engine.media.AudioGroup.tools + com.shlok.ezer.core.engine.media.TranscribeGroup.tools + com.shlok.ezer.core.engine.media.ImageGroup.tools + com.shlok.ezer.core.engine.media.VideoGroup.tools + com.shlok.ezer.core.engine.miniapp.MiniAppGroup.tools + com.shlok.ezer.core.engine.root.RootGroup.tools + com.shlok.ezer.core.calls.callAgentTools + com.shlok.ezer.core.engine.phonedata.PhoneDataGroup.tools + com.shlok.ezer.core.cap.appactions.AppActionsGroup.tools + CopyMediaToWorkspace + com.shlok.ezer.core.engine.media.DeviceFilesGroup.tools + com.shlok.ezer.core.engine.channels.channelOwnerAgentTools

fun knownTools(): ToolIndex = ToolIndex(allTools())

fun knownToolNames(): Set<String> = knownTools().names + DO_STEPS_TOOL

fun com.shlok.ezer.core.cap.phone.AppPacePlan.pagePacing(random: kotlin.random.Random = kotlin.random.Random.Default): PagePacing =
    if (global == com.shlok.ezer.core.cap.phone.OperatingPace.FAST) PagePacing.Off else PagePacing.human(random)
