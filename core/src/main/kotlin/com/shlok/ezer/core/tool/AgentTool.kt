package com.shlok.ezer.core.tool

import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.GateTarget
import com.shlok.ezer.core.action.Risk as ApprovalRisk
import kotlinx.serialization.json.JsonObject

enum class Risk { Read, Write, External }

enum class Entry { Opens, Alone }

enum class Concurrency { Serial, ParallelSafe }

enum class Verb {
    Observe, ListElements, Query, Collect, PhoneRun, DoEach, PhoneFind, PhoneExtract, PhoneDialog, PhoneEvent, PhoneGesture, PhoneCommand, Screenshot, ViewPastScreens, ViewUserScreen, Describe, FindVisually, Diagnose,
    Tap, TypeText, ClearText, Scroll, Swipe, Back, PressKey,
    ListApps, LaunchApp, OpenLink, ShareText, ShareAudio, ShareImage, ShareVideo, AppAfterTask, TakeUserApp, PresentToUser,
    SetAlarm, SetTimer, ShowAlarms, AddCalendarEvent, BulkAddCalendarEvents, SetWheel,
    Navigate, ReadPage, EvaluateJs, SiteCommand, Tabs, Downloads, Upload, SiteMode, Script, Interact, Capture, WaitFor, KeepOpen,
    RunCommand, RunBundledScript, PluginScript, ReadFile, WriteFile, SearchFiles, ShareFile, ViewImage,
    EditFile, ListFiles, JobStatus, JobOutput, JobStop,
    ListDeviceFiles, CopyDeviceFile, CopyMediaToWorkspace, SearchDeviceFiles, UpdateDeviceDirectoryDescription,
    AudioGenerate, AudioSave, AudioTranscribe, Speak,
    ImageGenerate, ImageEdit, ImageSave,
    VideoFrames, VideoInfo, VideoSave, VideoGenerate,
    MiniAppOpen, MiniAppQuery, MiniAppRun, MiniAppUndo, MiniAppSave,
    RootCommand,
    CallState, CallDial, CallAnswer, CallHangup, CallTakeover,
    Wait, AskUser, RequestConfirmation, AskForList, HandToUser, HandleObstacle, EndNotDone,
    KnowledgeSearch, KnowledgeRead, SkillSearch, SkillRead, SkillSave, SkillImport, MemorySearch, MemorySave, MemoryEdit, ProfileEdit, HistoryRead, NoticesRead, WebSearch, WebFetch, ChannelSendOwner,
    TaskMemorySearch, TaskMemoryTimeline, TaskMemoryStep,
    ScheduleTask,
    PhoneDataRead, PhoneDataWrite, SmsSend,
    AppActionsFind, AppActionRun,
    SpawnAgent, SettingsList, SettingsSet,
    SelfStatus, SelfOpenScreen, SelfOpenFile, SelfNotify, SelfCopy,
    SelfOpenBrowser, SelfSearch, SelfSites, SelfLogin, SelfConfirmLogin, SelfFavorites, SelfUserPage,
}

interface ToolInfo {
    val name: String
    val verb: Verb
    
    val capability: String?
    
    val batchable: Boolean
    
    val routable: Boolean
    
    val label: String?
    
    val sandboxCallable: Boolean get() = false
}

class ToolIndex(tools: Collection<ToolInfo>, private val former: (String) -> String? = { null }) {
    private val byName: Map<String, ToolInfo> = tools.associateBy { it.name }

    val names: Set<String> get() = byName.keys

    operator fun get(name: String?): ToolInfo? = name?.let { byName[it] ?: former(it)?.let(byName::get) }

    fun verb(name: String?): Verb? = get(name)?.verb

    
    fun nameOf(verb: Verb, capability: String? = null): String? =
        byName.values.firstOrNull { it.verb == verb && (capability == null || it.capability == capability) }?.name

    
    fun counterpart(name: String, to: String): String? = get(name)?.let { nameOf(it.verb, to) }
}

internal interface AgentTool : ToolInfo {
    val def: ToolDef
    override val capability: String? get() = null
    override val batchable: Boolean get() = false
    override val routable: Boolean get() = false
    override val label: String? get() = null
    
    val offScreen: Boolean get() = false
    val risk: Risk
    /** A read tool may have an optional write mode; that invocation must use the execution entry point. */
    fun readOnly(args: JsonObject): Boolean = readOnly
    
    val approvalRisk: ApprovalRisk? get() = null
    
    fun approvalRisk(args: JsonObject): ApprovalRisk? = approvalRisk

    /**
     * What the owner reads in [com.shlok.ezer.core.action.ApprovalMode.Ask] before this call runs. For calls that send, delete or change
     * something without a button on the screen that says so. Null: nothing to ask, or the screen or [approvalRisk] says it.
     */
    fun askFirst(args: JsonObject): ConfirmationRequest? = null

    /** Who gets it, for a call that writes to or rings a number without opening a chat. */
    fun recipient(args: JsonObject): Recipient? = null
    val concurrency: Concurrency get() = Concurrency.Serial
    
    val gateTarget: GateTarget? get() = null
    
    val composite: Boolean get() = false
    
    val boundedInside: Boolean get() = composite
    
    val entry: Entry? get() = null
    
    val withScreens: Boolean get() = false
    
    val yieldsToSteer: Boolean get() = false

    override val name: String get() = def.name
    
    fun def(ctx: ToolContext): ToolDef = def
    
    val promptFile: String get() = name
    val description: String get() = def.description
    
    val params: String get() = def.spec().parametersJsonSchema

    
    fun aimAt(o: JsonObject): String? = capability

    
    fun available(ctx: ToolContext): Boolean = true

    
    fun offered(ctx: ToolContext): Boolean = available(ctx)

    suspend fun execute(a: Args, ctx: ToolContext): ToolExecution

    
    val showsScreenAfter: Boolean get() = false

    
    val reportsEffect: Boolean get() = false

    
    val logged: Boolean get() = false
    val wideTarget: Boolean get() = false
    
    fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = null
    
    fun logTyped(o: JsonObject, r: ToolExecution): String? = null

    
    fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> = emptyList()
}

internal val AgentTool.writesScreen: Boolean get() = risk != Risk.Read && !offScreen && !composite

internal val AgentTool.readOnly: Boolean get() = risk == Risk.Read && !offScreen && !composite

/** [text]: what is sent. Empty for a call. */
data class Recipient(val number: String, val app: String, val text: String)
